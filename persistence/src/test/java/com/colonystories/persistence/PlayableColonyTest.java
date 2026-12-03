package com.colonystories.persistence;

import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import static com.colonystories.economy.internal.Economy.*;

import static com.colonystories.simulation.ColonySnapshot.*;

import static org.junit.jupiter.api.Assertions.*;

import com.colonystories.simulation.*;
import com.colonystories.simulation.ColonySnapshot.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

class PlayableColonyTest {
    @TempDir Path directory;
    private final H2SaveRepository saves = new H2SaveRepository();

    @Test
    void settleSaveDuringDeliveryReopenStoreAndRepairWithBalancedWood() {
        WorldState world = WorldState.newColony("Río del sur", 42);
        Colony colony = world.colony();
        assertEquals(64, world.snapshot().map().width());
        assertTrue(colony.snapshot().colonists().stream().allMatch(p -> p.role() == Role.FREE));
        int originalTrees = colony.snapshot().trees().size();
        for (Cell tree :
                List.of(
                        new Cell(26, 32),
                        new Cell(26, 34),
                        new Cell(37, 36),
                        new Cell(39, 31),
                        new Cell(28, 28),
                        new Cell(33, 37))) assertTrue(colony.markTree(tree, true));
        assertTrue(colony.addStockpile(new Cell(31, 29)));
        colony.assign(1, Role.GATHER);
        long cabin = colony.place(BuildingType.CABIN, new Cell(28, 33), 0);
        until(world, () -> building(colony, cabin).complete());
        long depot = colony.place(BuildingType.DEPOT, new Cell(34, 29), 0);
        until(
                world,
                () -> {
                    Colonist builder = colony.snapshot().colonists().get(1);
                    return building(colony, depot).progress() > 0
                            && builder.job().buildingId() == depot
                            && builder.job().action() == Action.DELIVER
                            && builder.cargo() > 0;
                });

        Path file = directory.resolve("sur.mv.db");
        saves.save(file, world.snapshot());
        assertEquals("Río del sur", saves.colonies(directory).getFirst().name());
        WorldState restored = WorldState.restore(new H2SaveRepository().load(file));
        Colony resumed = restored.colony();
        int elapsed = until(restored, () -> building(resumed, depot).complete());
        world.advanceTicks(elapsed);
        assertEquals(world.snapshot(), restored.snapshot());
        until(restored, () -> originalTrees - resumed.snapshot().trees().size() == 6);
        resumed.assign(1, Role.HAUL);
        var inside = building(resumed, depot).layout().inside();
        until(
                restored,
                () ->
                        inside.stream()
                                        .mapToInt(
                                                c -> resumed.snapshot().unitsAt(c, Resource.WOOD))
                                        .sum()
                                == 16);
        assertEquals(Role.HAUL, resumed.snapshot().colonists().getFirst().role());
        // Both residents use separate cabin berths, making the first repair due naturally.
        until(restored, () -> building(resumed, cabin).needsRepair());
        until(restored, () -> building(resumed, cabin).progress() > 2);
        saves.save(file, restored.snapshot());
        WorldState repairing = WorldState.restore(saves.load(file));
        int repairTicks =
                until(repairing, () -> !building(repairing.colony(), cabin).needsRepair());
        restored.advanceTicks(repairTicks);
        assertEquals(restored.snapshot(), repairing.snapshot());
        var end = remainingWood(repairing.colony().snapshot());
        assertEquals(
                6 * TREE_WOOD - BuildingType.CABIN.wood - BuildingType.DEPOT.wood - REPAIR_WOOD,
                end);
    }

    @Test
    void switchingRolesAndCancellingAPlanReleaseClaimsAndKeepAllWood() {
        WorldState world = WorldState.newColony("Claro", 8);
        Colony colony = world.colony();
        long id = colony.place(BuildingType.CABIN, new Cell(28, 33), 0);
        colony.markTree(new Cell(26, 32), true);
        colony.assign(1, Role.GATHER);
        until(world, () -> colony.snapshot().colonists().get(1).cargo() > 0);
        Colonist before = colony.snapshot().colonists().get(1);
        colony.assign(2, Role.HAUL);
        Colonist after = colony.snapshot().colonists().get(1);
        assertEquals(before.cargo(), after.cargo());
        assertEquals(Job.IDLE, after.job());
        until(world, () -> building(colony, id).delivered() > 0);
        assertTrue(colony.cancel(id));
        world.advanceTicks(30);
        assertEquals(TREE_WOOD, remainingWood(colony.snapshot()));
        assertTrue(colony.snapshot().colonists().stream().allMatch(p -> p.job().buildingId() == 0));
    }

    @Test
    void freeWorkersShareDistinctStandsAndPlansRejectBlockedApproaches() {
        WorldState world = WorldState.newColony("Bosque", 42);
        Colony colony = world.colony();
        Cell origin = new Cell(28, 33);
        long cabin = colony.place(BuildingType.CABIN, origin, 0);
        assertFalse(colony.preview(BuildingType.DEPOT, origin, 1).valid());
        assertFalse(colony.preview(BuildingType.CABIN, new Cell(0, 0), 0).valid());
        colony.markTree(new Cell(26, 32), true);
        colony.markTree(new Cell(26, 34), true);
        colony.assign(1, Role.GATHER);
        until(world, () -> building(colony, cabin).delivered() == BuildingType.CABIN.wood);
        colony.assign(1, Role.FREE);
        until(
                world,
                () ->
                        colony.snapshot().colonists().stream()
                                .allMatch(p -> p.job().action() == Action.WORK));
        var people = colony.snapshot().colonists();
        assertNotEquals(people.get(0).job().destination(), people.get(1).job().destination());
        until(world, () -> building(colony, cabin).complete());
        var layout = building(colony, cabin).layout();
        assertTrue(layout.walls().stream().noneMatch(colony::walkable));
        assertTrue(colony.walkable(layout.door()));
        until(
                world,
                () ->
                        colony.snapshot().colonists().stream()
                                .allMatch(
                                        p ->
                                                p.job().action() == Action.SHELTER
                                                        && p.position()
                                                                .equals(p.job().destination())));
        assertNotEquals(
                colony.snapshot().colonists().get(0).position(),
                colony.snapshot().colonists().get(1).position());
    }

    @Test
    void theFirstTreeStartsTheCabinAndCancellingReturnsTheDeliveredMaterial() {
        WorldState world = WorldState.newColony("Primer árbol", 42);
        Colony colony = world.colony();
        long cabin = colony.place(BuildingType.CABIN, new Cell(28, 33), 0);
        colony.markTree(new Cell(26, 32), true);
        colony.assign(1, Role.GATHER);
        world.advanceTicks(160);
        Building site = building(colony, cabin);
        assertEquals(TREE_WOOD, site.delivered());
        assertTrue(site.progress() > 0 && site.progress() < site.workNeeded());
        assertFalse(site.complete());
        assertTrue(colony.cancel(cabin));
        assertEquals(TREE_WOOD, remainingWood(colony.snapshot()));
    }

    @Test
    void savingOnTheWayToEatPreservesTheRationAndThePausedWork() {
        WorldState world = WorldState.newColony("Primera cosecha", 42);
        Colony colony = world.colony();
        Cell bush = new Cell(29, 27);
        Cell foodStockpile = new Cell(38, 34);
        assertTrue(colony.markBush(bush, true));
        assertTrue(colony.addStockpile(foodStockpile, Stockpile.FOOD));
        world.advanceTicks(HUNGER_CRITICAL - 2);
        assertEquals(6, colony.snapshot().unitsAt(foodStockpile, Resource.FOOD));
        assertTrue(colony.assign(1, Role.GATHER));
        assertTrue(colony.assign(2, Role.GATHER));
        Cell tree = new Cell(26, 34);
        assertTrue(colony.markTree(tree, true));
        world.advanceTicks(1);
        Job felling = colony.snapshot().colonists().getFirst().job();
        assertEquals(Action.CHOP, felling.action());
        world.advanceTicks(1);
        var eating = colony.snapshot().colonists().getFirst();
        assertEquals(Action.EAT, eating.job().action());
        assertEquals(felling, eating.pausedJob());
        Path file = directory.resolve("hambre.mv.db");

        saves.save(file, world.snapshot());
        WorldState restored = WorldState.restore(saves.load(file));

        assertEquals(world.snapshot(), restored.snapshot());
        restored.advanceTicks(100);
        world.advanceTicks(100);
        assertEquals(world.snapshot(), restored.snapshot());
        assertFalse(restored.snapshot().colony().trees().containsKey(tree));
        assertEquals(4, restored.snapshot().colony().unitsAt(foodStockpile, Resource.FOOD));
    }

    @Test
    void savingDuringFoodTransportPreservesTheCargoTypeAndDestination() {
        WorldState world = WorldState.newColony("Raciones en tránsito", 42);
        Cell foodStockpile = new Cell(38, 34);
        assertTrue(world.colony().addStockpile(foodStockpile, Stockpile.FOOD));
        until(world, () -> world.colony().snapshot().colonists().stream()
                .anyMatch(person -> person.cargoType() == Resource.FOOD));
        Path file = directory.resolve("raciones.mv.db");

        saves.save(file, world.snapshot());
        WorldState restored = WorldState.restore(saves.load(file));

        assertEquals(world.snapshot(), restored.snapshot());
        restored.advanceTicks(30);
        assertEquals(2, restored.snapshot().colony().unitsAt(foodStockpile, Resource.FOOD));
        assertEquals(0, remainingWood(restored.snapshot().colony()));
    }

    private static int remainingWood(ColonySnapshot state) {
        return state.piles().values().stream()
                .filter(pile -> pile.resource() == Resource.WOOD).mapToInt(ItemStack::units).sum()
                + state.colonists().stream().filter(p -> p.cargoType() == Resource.WOOD)
                        .mapToInt(Colonist::cargo).sum()
                + state.buildings().stream().mapToInt(Building::delivered).sum();
    }

    private static Building building(Colony colony, long id) {
        return colony.snapshot().buildings().stream()
                .filter(b -> b.id() == id)
                .findFirst()
                .orElseThrow();
    }

    private static int until(WorldState world, BooleanSupplier condition) {
        for (int ticks = 0; ticks < 4000; ticks++) {
            if (condition.getAsBoolean()) return ticks;
            world.advanceTicks(1);
        }
        fail("La tarea quedó bloqueada: " + world.colony().snapshot().colonists());
        return 0;
    }
}
