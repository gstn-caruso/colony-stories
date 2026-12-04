package com.colonystories.persistence;

import com.colonystories.economy.internal.Bush;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.economy.internal.Tree;
import static com.colonystories.economy.internal.Economy.*;

import static com.colonystories.simulation.ColonySnapshot.*;

import static org.junit.jupiter.api.Assertions.*;

import com.colonystories.simulation.*;
import com.colonystories.simulation.ColonySnapshot.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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
        int originalTrees = colony.snapshot().trees().size();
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
        int treesFelled = originalTrees - colony.snapshot().trees().size();
        assertEquals(treesFelled * TREE_WOOD, remainingWood(colony.snapshot()));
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
        assertFalse(colony.walkable(layout.door()));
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
        Cell tree = new Cell(26, 32);
        WorldSnapshot initial = WorldState.newColony("Primer árbol", 42).snapshot();
        ColonySnapshot resources = initial.colony();
        var singleTree = new ColonySnapshot(Map.of(tree, resources.trees().get(tree)), resources.bushes(),
                resources.piles(), resources.stockpiles(), resources.buildings(), resources.colonists());
        WorldState world = WorldState.restore(new WorldSnapshot(initial.name(), initial.tick(), initial.nextEntityId(),
                initial.generationSeed(), initial.randomState(), initial.nextCommandSequence(), initial.map(),
                initial.pendingCommands(), singleTree));
        Colony colony = world.colony();
        long cabin = colony.place(BuildingType.CABIN, new Cell(28, 33), 0);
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
    void savingDuringAutomaticFellingPreservesTheWorkAndSuppliesTheCabin() {
        WorldState world = WorldState.newColony("Tala para la obra", 42);
        Colony colony = world.colony();
        int originalTrees = colony.snapshot().trees().size();
        long cabin = colony.place(BuildingType.CABIN, new Cell(28, 33), 0);
        world.advanceTicks(1);
        var settlers = colony.snapshot().colonists();
        assertTrue(settlers.stream().allMatch(p -> p.job().action() == Action.CHOP && p.job().buildingId() == cabin));
        assertNotEquals(settlers.getFirst().job().source(), settlers.getLast().job().source());
        Cell target = settlers.getFirst().job().source();
        until(world, () -> colony.snapshot().trees().get(target).progress() > 0);
        assertFalse(colony.snapshot().trees().get(target).marked());

        Path file = directory.resolve("tala-para-obra.mv.db");
        saves.save(file, world.snapshot());
        WorldState restored = WorldState.restore(saves.load(file));
        assertEquals(world.snapshot(), restored.snapshot());
        int elapsed = until(restored, () -> building(restored.colony(), cabin).complete());
        world.advanceTicks(elapsed);
        assertEquals(world.snapshot(), restored.snapshot());
        assertEquals(2, originalTrees - restored.snapshot().colony().trees().size());
        assertEquals(2 * TREE_WOOD - BuildingType.CABIN.wood, remainingWood(restored.snapshot().colony()));
    }

    @Test
    void aPlanOverResidentsAndResourcesCanBeSavedDuringClearingAndFinished() {
        Cell origin = new Cell(5, 5);
        var layout = BuildingType.CABIN.layout(origin, 0);
        Cell bush = origin.plus(2, 0);
        Cell crop = origin.plus(2, 1);
        Cell stockpile = origin.plus(3, 0);
        var trees = Map.of(layout.door(), new Tree(false, 0), layout.approach(), new Tree(false, 0));
        var colonists = List.of(new Colonist(1, "Alba", origin, Role.FREE, 0, Job.IDLE),
                new Colonist(2, "Bruno", new Cell(5, 3), Role.FREE, 0, Job.IDLE));
        var resources = new ColonySnapshot(trees, Map.of(bush, new Bush(false, 4)),
                Map.of(stockpile, new ItemStack(Resource.WOOD, BuildingType.CABIN.wood)),
                Map.of(stockpile, Stockpile.WOOD), List.of(), colonists,
                Map.of(crop, new FoodPlot(FoodPlot.Kind.VEGETABLE, 18, 32, 6)));
        var map = new MapSnapshot(18, 14, Collections.nCopies(18 * 14, Terrain.GRASS));
        var world = WorldState.restore(new WorldSnapshot("Preparación", 0, 3, 42, 42, 1, map, List.of(), resources));
        Colony colony = world.colony();

        assertTrue(colony.preview(BuildingType.CABIN, origin, 0).valid());
        long building = colony.place(BuildingType.CABIN, origin, 0);
        assertTrue(colony.siteNeedsClearing(building));
        until(world, () -> colony.snapshot().colonists().stream().anyMatch(p -> p.job().action() == Action.HARVEST
                && p.job().buildingId() == building));
        Path file = directory.resolve("despeje.mv.db");
        saves.save(file, world.snapshot());
        WorldState restored = WorldState.restore(saves.load(file));
        assertEquals(world.snapshot(), restored.snapshot());

        int elapsed = until(restored, () -> building(restored.colony(), building).complete());
        world.advanceTicks(elapsed);
        assertEquals(world.snapshot(), restored.snapshot());
        var after = restored.snapshot().colony();
        assertTrue(after.trees().isEmpty());
        assertTrue(after.bushes().isEmpty());
        assertTrue(after.foodPlots().isEmpty());
        assertTrue(after.stockpiles().isEmpty());
        assertTrue(layout.footprint().stream().noneMatch(after.piles()::containsKey));
        assertTrue(after.colonists().stream().noneMatch(p -> layout.walls().contains(p.position())));
        assertEquals(10, after.piles().values().stream().filter(pile -> pile.resource() == Resource.FOOD)
                .mapToInt(ItemStack::units).sum() + after.colonists().stream()
                .filter(p -> p.cargoType() == Resource.FOOD).mapToInt(Colonist::cargo).sum());
        assertEquals(2 * TREE_WOOD, remainingWood(after));
    }

    @Test
    void savingOnTheWayToEatPreservesTheRationAndThePausedWork() {
        verifyMealRoundTrip(false);
        verifyMealRoundTrip(true);
    }

    @Test
    void savingBeforeASharedMealPreservesItsOutcomeAndRecordsTheExperienceOnce() {
        var map = new MapSnapshot(12, 8, Collections.nCopies(96, Terrain.GRASS));
        Cell ration = new Cell(8, 5);
        var memory = new ScarcityMemory(List.of(3L), Map.of(), null);
        var alba = new Colonist(1, "Alba", new Cell(1, 2), Role.FREE, null, 0,
                Job.IDLE, HUNGER_CRITICAL - 1, MAX_HEALTH, Job.IDLE, Map.of(), 0, 0, memory);
        var bruno = new Colonist(2, "Bruno", new Cell(2, 2), Role.FREE, null, 0,
                Job.IDLE, HUNGER_CRITICAL + 59, MAX_HEALTH, Job.IDLE);
        var colony = new ColonySnapshot(Map.of(), Map.of(), Map.of(ration, new ItemStack(Resource.FOOD, 1)),
                Map.of(), List.of(), List.of(alba, bruno));
        var original = WorldState.restore(new WorldSnapshot("Escasez", 20, 3, 42, 42, 1, map, List.of(), colony));
        original.advanceTicks(1);
        var pending = original.snapshot();
        assertEquals(RationDecision.Status.PENDING, pending.colony().colonists().getFirst().scarcity().lastDecision().status());
        assertEquals(2, pending.colony().colonists().getFirst().generosity(42));
        assertEquals(Action.EAT, pending.colony().colonists().getLast().job().action());
        assertEquals(Map.of(), pending.colony().colonists().getLast().scarcity().sharesReceived());

        Path file = directory.resolve("cesion.mv.db");
        saves.save(file, pending);
        WorldState resumed = WorldState.restore(saves.load(file));
        assertEquals(pending, resumed.snapshot());

        original.advanceTicks(40);
        resumed.advanceTicks(40);
        assertEquals(original.snapshot(), resumed.snapshot());
        var completed = resumed.snapshot();
        assertEquals(0, completed.colony().unitsAt(ration, Resource.FOOD));
        var giver = completed.colony().colonists().getFirst().scarcity();
        assertEquals(List.of(3L), giver.maximumHungerTicks());
        assertEquals(RationDecision.Status.SHARED, giver.lastDecision().status());
        assertEquals(2, giver.lastDecision().generosity());
        assertEquals(3, completed.colony().colonists().getFirst().generosity(42));
        assertEquals(Map.of(1L, 1), completed.colony().colonists().getLast().scarcity().sharesReceived());

        saves.save(file, completed);
        WorldState loadedAgain = WorldState.restore(saves.load(file));
        loadedAgain.advanceTicks(40);
        assertEquals(3, loadedAgain.snapshot().colony().colonists().getFirst().generosity(42));
        assertEquals(Map.of(1L, 1), loadedAgain.snapshot().colony().colonists().getLast().scarcity().sharesReceived());
    }

    private void verifyMealRoundTrip(boolean cancelWhileEating) {
        WorldState world = WorldState.newColony("Primera cosecha", 42);
        Colony colony = world.colony();
        Cell bush = new Cell(29, 27);
        Cell foodStockpile = new Cell(38, 34);
        assertTrue(colony.assign(1, Role.FARM));
        assertTrue(colony.markBush(bush, true));
        assertTrue(colony.addStockpile(foodStockpile, Stockpile.FOOD));
        world.advanceTicks(HUNGER_CRITICAL - 2);
        assertEquals(6, colony.snapshot().unitsAt(foodStockpile, Resource.FOOD));
        assertTrue(colony.assign(1, Role.GATHER));
        assertTrue(colony.assign(2, Role.GATHER));
        Cell tree = new Cell(26, 34);
        assertTrue(colony.markTree(tree, true));
        world.advanceTicks(1);
        var working = colony.snapshot().colonists().getFirst();
        Job felling = working.job();
        assertEquals(Action.CHOP, felling.action());
        assertEquals(JobReason.HELPING, felling.reason());
        assertNotEquals(0, working.boldnessAdjustment());
        world.advanceTicks(1);
        var eating = colony.snapshot().colonists().getFirst();
        assertEquals(Action.EAT, eating.job().action());
        assertEquals(JobReason.CRITICAL_HUNGER, eating.job().reason());
        assertEquals(working.boldnessAdjustment(), eating.boldnessAdjustment());
        assertEquals(felling, eating.pausedJob());
        Path file = directory.resolve("hambre.mv.db");

        saves.save(file, world.snapshot());
        WorldState restored = WorldState.restore(saves.load(file));

        assertEquals(world.snapshot(), restored.snapshot());
        if (cancelWhileEating) {
            assertTrue(world.colony().markTree(tree, false));
            assertTrue(restored.colony().markTree(tree, false));
            assertEquals(Job.IDLE, restored.colony().snapshot().colonists().getFirst().pausedJob());
        }
        restored.advanceTicks(100);
        world.advanceTicks(100);
        assertEquals(world.snapshot(), restored.snapshot());
        assertEquals(cancelWhileEating, restored.snapshot().colony().trees().containsKey(tree));
        Colonist after = restored.snapshot().colony().colonists().getFirst();
        assertEquals(Math.min(4, working.boldness(42) + (cancelWhileEating ? 0 : 1)), after.boldness(42));
        assertEquals(4, restored.snapshot().colony().unitsAt(foodStockpile, Resource.FOOD));
    }

    @Test
    void savingOnTheWayToBedAndDuringSleepContinuesLikeAnUninterruptedColony() {
        Cell stockpile = new Cell(3, 2);
        Job delivery = new Job(Action.DELIVER, 0, null, stockpile, 2);
        var cabin = new Building(3, BuildingType.CABIN, new Cell(6, 4), 0, true, 0, 0, FULL_CONDITION);
        var colonists = List.of(
                new Colonist(1, "Alba", new Cell(7, 2), Role.HAUL, Resource.WOOD, 2, delivery, 0,
                        MAX_HEALTH, Job.IDLE, Map.of(), 0, FATIGUE_REST_THRESHOLD - 1),
                new Colonist(2, "Bruno", new Cell(8, 2), Role.FREE, 0, Job.IDLE));
        var colony = new ColonySnapshot(Map.of(), Map.of(), Map.of(), Map.of(stockpile, Stockpile.WOOD),
                List.of(cabin), colonists);
        var map = new MapSnapshot(16, 12, Collections.nCopies(16 * 12, Terrain.GRASS));
        WorldState continuous = WorldState.restore(new WorldSnapshot("Descanso", 0, 4, 42, 42, 1, map,
                List.of(), colony));

        continuous.advanceTicks(1);
        Colonist traveling = continuous.colony().snapshot().colonists().getFirst();
        assertEquals(Action.REST, traveling.job().action());
        assertNotEquals(traveling.job().destination(), traveling.position());
        assertEquals(delivery, traveling.pausedJob());
        Path travelingSave = directory.resolve("camino-a-la-cama.mv.db");
        saves.save(travelingSave, continuous.snapshot());
        WorldState fromTravel = WorldState.restore(saves.load(travelingSave));
        assertEquals(continuous.snapshot(), fromTravel.snapshot());

        continuous.advanceTicks(3);
        Colonist sleeping = continuous.colony().snapshot().colonists().getFirst();
        assertEquals(traveling.job(), sleeping.job());
        assertEquals(sleeping.job().destination(), sleeping.position());
        assertEquals(traveling.fatigue() + 2 - REST_RECOVERY, sleeping.fatigue());
        Path sleepingSave = directory.resolve("durmiendo.mv.db");
        saves.save(sleepingSave, continuous.snapshot());
        WorldState fromSleep = WorldState.restore(saves.load(sleepingSave));
        assertEquals(continuous.snapshot(), fromSleep.snapshot());

        continuous.advanceTicks(60);
        for (WorldState restored : List.of(fromTravel, fromSleep)) {
            restored.advanceTicks(continuous.snapshot().tick() - restored.snapshot().tick());
            assertEquals(continuous.snapshot(), restored.snapshot());
            assertEquals(2, restored.colony().snapshot().unitsAt(stockpile, Resource.WOOD));
        }
    }

    @Test
    void buildsAnEnclosedRoomAndPersistsABedOwnerAndTheirRestReservation() {
        WorldState world = WorldState.newColony("Primer cuarto", 42);
        Colony colony = world.colony();
        RoomPlan room = new RoomPlan(new Cell(32, 33), new Cell(28, 30));
        Cell door = new Cell(30, 30);
        Cell foot = new Cell(29, 31);
        assertTrue(colony.previewRoom(room, null).valid());
        assertThrows(IllegalArgumentException.class, () -> colony.placeRoom(room, room.min()));
        assertTrue(colony.snapshot().buildings().isEmpty());

        long doorId = colony.placeRoom(room, door);
        long bedId = colony.place(BuildingType.BED, foot, 0);
        assertFalse(colony.preview(BuildingType.BED, foot, 0).valid());
        assertEquals(BuildingType.DOOR, building(colony, doorId).type());
        assertEquals(0, colony.roomSize(foot));
        assertTrue(colony.walkable(room.min()));
        until(world, () -> building(colony, bedId).complete()
                && colony.snapshot().buildings().stream().allMatch(Building::complete));

        assertEquals(6, colony.roomSize(foot));
        assertEquals(0, colony.roomSize(door.plus(0, -1)));
        assertTrue(colony.setDoorOpen(doorId, true));
        assertTrue(colony.walkable(door));
        assertFalse(colony.walkable(room.min()));
        assertFalse(colony.walkable(foot));
        assertTrue(colony.assignBedOwner(bedId, 2));
        until(world, () -> colony.snapshot().colonists().getLast().job().buildingId() == bedId
                && colony.snapshot().colonists().getLast().job().action() == Action.REST);
        Colonist owner = colony.snapshot().colonists().getLast();
        assertNotEquals(Action.REST, colony.snapshot().colonists().getFirst().job().action());
        assertEquals(foot, owner.job().destination());

        Path file = directory.resolve("cuarto.mv.db");
        saves.save(file, world.snapshot());
        WorldState resumed = WorldState.restore(saves.load(file));
        assertEquals(world.snapshot(), resumed.snapshot());
        assertEquals(2, building(resumed.colony(), bedId).ownerId());
        int ticks = until(resumed, () -> resumed.colony().snapshot().colonists().getLast().fatigue() == 0);
        world.advanceTicks(ticks);
        assertEquals(world.snapshot(), resumed.snapshot());
        assertTrue(resumed.colony().assignBedOwner(bedId, 0));
        until(resumed, () -> resumed.colony().snapshot().colonists().getFirst().job().action() == Action.REST);
        assertEquals(bedId, resumed.colony().snapshot().colonists().getFirst().job().buildingId());
        assertTrue(resumed.colony().assignBedOwner(bedId, 2));
        assertNotEquals(Action.REST, resumed.colony().snapshot().colonists().getFirst().job().action());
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
