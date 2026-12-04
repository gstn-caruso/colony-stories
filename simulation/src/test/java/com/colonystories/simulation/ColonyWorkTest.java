package com.colonystories.simulation;

import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.economy.internal.Tree;
import static com.colonystories.economy.internal.Economy.*;

import static com.colonystories.simulation.ColonySnapshot.*;

import static org.junit.jupiter.api.Assertions.*;

import com.colonystories.simulation.ColonySnapshot.*;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

class ColonyWorkTest {
    private static final Cell OUTDOOR = new Cell(2, 4);
    private static final Cell DEPOT = new Cell(8, 6);

    @Test
    void twoFreeColonistsFellMarkedTreesBuildTheCabinAndStoreTheSurplus() {
        WorldState world = WorldState.newColony("Trabajo compartido", 42);
        Colony colony = world.colony();
        int initialTrees = colony.snapshot().trees().size();
        colony.markTree(new Cell(26, 32), true);
        colony.markTree(new Cell(26, 34), true);
        Cell stockpile = new Cell(31, 29);
        assertTrue(colony.addStockpile(stockpile));
        colony.place(BuildingType.CABIN, new Cell(28, 33), 0);

        world.advanceTicks(1);
        var workers = colony.snapshot().colonists();
        assertTrue(workers.stream().allMatch(p -> p.job().action() == Action.CHOP));
        assertNotEquals(workers.getFirst().job().source(), workers.getLast().job().source());

        world.advanceTicks(250);
        ColonySnapshot settled = colony.snapshot();
        assertTrue(settled.buildings().getFirst().complete());
        assertEquals(initialTrees - 2, settled.trees().size());
        assertEquals(2 * TREE_WOOD - BuildingType.CABIN.wood, settled.unitsAt(stockpile, Resource.WOOD));
        assertEquals(1, settled.piles().values().stream().filter(pile -> pile.resource() == Resource.WOOD).count());
        assertTrue(settled.colonists().stream().allMatch(p -> p.role() == Role.FREE));
    }

    @Test
    void theSpecialistClaimsWorkFirstAndTheFreeColonistCoversTheOtherJob() {
        Cell looseWood = new Cell(3, 4);
        Cell tree = new Cell(4, 3);
        for (Role specialist : List.of(Role.HAUL, Role.GATHER)) {
            var settlers = List.of(person(1, Role.FREE), person(2, specialist));
            var world =
                    flat(
                            List.of(),
                            Map.of(looseWood, TREE_WOOD),
                            settlers,
                            Map.of(tree, new Tree(true, 0)));
            world.advanceTicks(1);
            var workers = world.colony().snapshot().colonists();
            assertEquals(
                    specialist == Role.HAUL ? Action.PICK_UP : Action.CHOP,
                    workers.getLast().job().action());
            assertEquals(
                    specialist == Role.HAUL ? Action.CHOP : Action.PICK_UP,
                    workers.getFirst().job().action());
        }
    }

    @Test
    void residentsChooseVacanciesByPreferenceAndKeepTheirOccupiedPosts() {
        WorldState world = WorldState.newColony("Puestos", 42);
        Colony colony = world.colony();
        var settlers = colony.snapshot().colonists();
        var alba = settlers.getFirst().professionInterests(42);
        var bruno = settlers.getLast().professionInterests(42);
        assertFalse(alba.containsValue(ProfessionInterest.PASSIONATE));
        assertNotEquals(alba, bruno);
        Role preferred = Role.PROFESSIONS.stream().filter(role -> alba.get(role).compareTo(bruno.get(role)) > 0)
                .findFirst().orElseThrow();
        Role other = Role.PROFESSIONS.stream().filter(role -> role != preferred).findFirst().orElseThrow();

        assertTrue(colony.setProfessionSlots(preferred, 1));
        assertEquals(preferred, colony.snapshot().colonists().getFirst().role());
        assertTrue(colony.setProfessionSlots(other, 2));
        var staffed = colony.snapshot();
        assertEquals(2, staffed.slots(other));
        assertEquals(1, staffed.occupiedSlots(other));
        assertEquals(preferred, staffed.colonists().getFirst().role());

        assertTrue(colony.setProfessionSlots(preferred, 0));
        assertEquals(2, colony.snapshot().occupiedSlots(other));
        assertTrue(colony.setProfessionSlots(other, 0));
        assertTrue(colony.snapshot().colonists().stream().allMatch(person -> person.role() == Role.FREE));
    }

    @Test
    void fellingAndConstructionAwardExperienceForWorkEvenWhenAQuotaClosesInFlight() {
        Cell tree = new Cell(4, 3);
        Building site = new Building(3, BuildingType.CABIN, new Cell(8, 5), 0, false,
                BuildingType.CABIN.wood, 0, FULL_CONDITION);
        WorldState world = flat(List.of(site), Map.of(), List.of(person(1, Role.FREE), person(2, Role.FREE)),
                Map.of(tree, new Tree(true, 0)));
        Colony colony = world.colony();
        assertTrue(colony.setProfessionSlots(Role.LUMBER, 1));
        assertTrue(colony.setProfessionSlots(Role.BUILD, 1));
        world.advanceTicks(1);
        Colonist lumberjack = colony.snapshot().colonists().stream()
                .filter(person -> person.role() == Role.LUMBER).findFirst().orElseThrow();
        assertEquals(Action.CHOP, lumberjack.job().action());
        assertEquals(0, lumberjack.experienceIn(Role.LUMBER));
        assertTrue(colony.snapshot().colonists().stream()
                .anyMatch(person -> person.role() == Role.BUILD && person.job().action() == Action.WORK));

        assertTrue(colony.setProfessionSlots(Role.LUMBER, 0));
        Colonist released = colony.snapshot().colonists().stream()
                .filter(person -> person.id() == lumberjack.id()).findFirst().orElseThrow();
        assertEquals(Role.FREE, released.role());
        assertEquals(lumberjack.job(), released.job());
        world.advanceTicks(100);

        var after = colony.snapshot();
        assertTrue(after.buildings().getFirst().complete());
        assertEquals(TREE_WOOD, after.colonists().stream().mapToInt(person -> person.experienceIn(Role.LUMBER)).sum());
        assertEquals(site.workNeeded(), after.colonists().stream().mapToInt(person -> person.experienceIn(Role.BUILD)).sum());
    }

    @Test
    void unmarkingAnActiveFellingJobKeepsTheTreeAndItsProgress() {
        Cell treeCell = new Cell(4, 3);
        Cell stand = new Cell(4, 2);
        int progress = CHOP_TICKS - 1;
        var worker = new Colonist(
                1, "Colono 1", stand, Role.GATHER, 0,
                new Job(Action.CHOP, 0, treeCell, stand, 0));
        WorldState world = flat(
                List.of(), Map.of(), List.of(worker, person(2, Role.HAUL)),
                Map.of(treeCell, new Tree(true, progress)));
        Colony colony = world.colony();

        assertTrue(colony.markTree(treeCell, false));
        assertFalse(colony.markTree(treeCell, false));
        world.advanceTicks(CHOP_TICKS);
        ColonySnapshot after = colony.snapshot();
        assertEquals(new Tree(false, progress), after.trees().get(treeCell));
        assertTrue(after.piles().isEmpty());
        assertEquals(Action.IDLE, after.colonists().getFirst().job().action());
    }

    @Test
    void cancellingConstructionStopsAutomaticFellingAndKeepsTheTreesProgress() {
        Cell tree = new Cell(1, 2);
        WorldState world = flat(List.of(), Map.of(), List.of(person(1, Role.GATHER), person(2, Role.FREE)),
                Map.of(tree, new Tree(false, 0)));
        Colony colony = world.colony();
        long plan = colony.place(BuildingType.CABIN, new Cell(4, 7), 0);
        world.advanceTicks(1);
        assertEquals(plan, colony.snapshot().colonists().getFirst().job().buildingId());
        assertEquals(new Tree(false, 1), colony.snapshot().trees().get(tree));

        assertTrue(colony.cancel(plan));
        world.advanceTicks(CHOP_TICKS);
        assertEquals(new Tree(false, 1), colony.snapshot().trees().get(tree));
        assertTrue(colony.snapshot().piles().isEmpty());
    }

    @Test
    void woodInStorageAndInTransitSuppliesConstructionWithoutFelling() {
        Cell tree = new Cell(1, 2);
        var carrier = person(2, Role.FREE).carry(Resource.WOOD, 3, Job.IDLE);
        WorldState world = flat(List.of(), Map.of(OUTDOOR, 5), List.of(person(1, Role.GATHER), carrier),
                Map.of(tree, new Tree(false, 0)));
        Colony colony = world.colony();
        colony.place(BuildingType.CABIN, new Cell(4, 7), 0);
        world.advanceTicks(120);
        assertTrue(colony.snapshot().buildings().getFirst().complete());
        assertEquals(new Tree(false, 0), colony.snapshot().trees().get(tree));
    }

    @Test
    void aWorkerStepsOffTheWallBeforeTheBuilderFinishesIt() {
        Cell origin = new Cell(5, 5);
        var plan = new Building(3, BuildingType.CABIN, origin, 0, false, BuildingType.CABIN.wood,
                BuildingType.CABIN.work - 1, FULL_CONDITION);
        Cell stand = plan.layout().inside().getFirst();
        Cell tree = origin.plus(-1, 0);
        var builder = new Colonist(1, "Alba", stand, Role.FREE, 0, new Job(Action.WORK, plan.id(), null, stand, 0));
        var gatherer = new Colonist(2, "Bruno", origin, Role.GATHER, 0, new Job(Action.CHOP, 0, tree, origin, 0));
        WorldState world = flat(List.of(plan), Map.of(), List.of(builder, gatherer), Map.of(tree, new Tree(true, 0)));

        world.advanceTicks(1);
        var after = world.colony().snapshot();
        assertFalse(after.buildings().getFirst().complete());
        assertEquals(Action.MOVE, after.colonists().getLast().job().action());
        world.advanceTicks(4);
        after = world.colony().snapshot();
        assertTrue(after.buildings().getFirst().complete());
        assertFalse(plan.layout().walls().contains(after.colonists().getLast().position()));
    }

    @Test
    void removingAStockpileReleasesIncomingJobsAndPreservesWood() {
        Cell source = new Cell(4, 1);
        var picker = person(1, Role.HAUL)
                .assign(new Job(Action.PICK_UP, 0, source, OUTDOOR, 4));
        var carrier = person(2, Role.HAUL).carry(
                Resource.WOOD, 3, new Job(Action.DELIVER, 0, null, OUTDOOR, 3));
        Map<Cell, Integer> piles = Map.of(source, 4, OUTDOOR, 2);
        WorldState world = flat(List.of(), piles, List.of(picker, carrier));
        Colony colony = world.colony();

        assertTrue(colony.removeStockpile(OUTDOOR));
        assertFalse(colony.removeStockpile(OUTDOOR));
        ColonySnapshot after = colony.snapshot();
        assertTrue(after.stockpiles().isEmpty());
        assertEquals(woodPiles(piles), after.piles());
        assertEquals(3, after.colonists().getLast().cargo());
        assertTrue(after.colonists().stream().allMatch(p -> p.job().action() == Action.IDLE));

        Cell newStockpile = new Cell(5, 4);
        assertTrue(colony.addStockpile(newStockpile));
        world.advanceTicks(60);
        assertEquals(woodPiles(Map.of(newStockpile, 9)), colony.snapshot().piles());
    }

    @Test
    void aRotatedDepotReceivesOutdoorWoodThroughItsDoorAndSuppliesTheNextPlan() {
        Building depot = new Building(3, BuildingType.DEPOT, DEPOT, 1, true, 0, 0, FULL_CONDITION);
        var settlers = List.of(person(1, Role.HAUL), person(2, Role.GATHER));
        WorldState world = flat(List.of(depot), Map.of(OUTDOOR, 12), settlers);
        Colony colony = world.colony();
        var layout = depot.layout();
        boolean enteredWithWood = false;
        for (int i = 0; i < 150; i++) {
            world.advanceTicks(1);
            Colonist carrier = colony.snapshot().colonists().getFirst();
            assertFalse(layout.walls().contains(carrier.position()));
            if (carrier.cargo() > 0 && carrier.position().equals(layout.door()))
                enteredWithWood = true;
        }
        assertTrue(enteredWithWood);
        assertEquals(
                12,
                layout.inside().stream()
                        .mapToInt(c -> colony.snapshot().unitsAt(c, Resource.WOOD))
                        .sum());
        assertFalse(colony.snapshot().piles().containsKey(OUTDOOR));

        colony.place(BuildingType.CABIN, new Cell(4, 2), 2);
        world.advanceTicks(150);
        Building cabin = colony.snapshot().buildings().getLast();
        assertEquals(cabin.cost(), cabin.delivered());
        assertEquals(0, cabin.progress());
        colony.assign(2, Role.FREE);
        world.advanceTicks(60);
        assertTrue(colony.snapshot().buildings().getLast().complete());
        assertEquals(
                4, colony.snapshot().piles().values().stream().mapToInt(ItemStack::units).sum());
    }

    @Test
    void sharedPickupReservesOnlyAvailableUnitsAndRoleChangeReleasesTheUncollectedShare() {
        var settlers = List.of(person(1, Role.FREE), person(2, Role.FREE));
        var world = flat(List.of(), Map.of(OUTDOOR, 5), settlers);
        Colony colony = world.colony();
        long siteId = colony.place(BuildingType.CABIN, new Cell(4, 7), 0);
        world.advanceTicks(1);
        var working = colony.snapshot().colonists();
        assertTrue(
                working.stream()
                        .allMatch(
                                p ->
                                        p.job().action() == Action.PICK_UP
                                                && p.job().source().equals(OUTDOOR)));
        assertEquals(5, working.stream().mapToInt(p -> p.job().units()).sum());
        colony.assign(1, Role.GATHER);
        world.advanceTicks(100);
        Building site = colony.snapshot().buildings().getFirst();
        assertEquals(siteId, site.id());
        assertEquals(5, site.delivered());
        assertTrue(colony.snapshot().piles().isEmpty());
        assertTrue(colony.cancel(siteId));
        assertEquals(woodPiles(Map.of(site.layout().door(), 5)), colony.snapshot().piles());
    }

    @Test
    void repairsWithAvailableMaterialsTakePriorityAndUnfundedRepairsAllowConstruction() {
        Building firstPlan =
                new Building(3, BuildingType.CABIN, new Cell(3, 7), 0, false, 8, 0, FULL_CONDITION);
        Building damaged = new Building(4, BuildingType.DEPOT, DEPOT, 2, true, 0, 0, 7400);
        var settlers = List.of(person(1, Role.FREE), person(2, Role.GATHER));
        var funded = flat(List.of(firstPlan, damaged), Map.of(OUTDOOR, 2), settlers);
        funded.advanceTicks(1);
        assertEquals(
                damaged.id(), funded.colony().snapshot().colonists().getFirst().job().buildingId());
        var unfunded = flat(List.of(firstPlan, damaged), Map.of(), settlers);
        unfunded.advanceTicks(1);
        assertEquals(
                firstPlan.id(),
                unfunded.colony().snapshot().colonists().getFirst().job().buildingId());
    }

    @Test
    void previewIdentifiesTheWaterAtTheEntranceBeforeAnyPlanOrIdIsCommitted() {
        WorldState world =
                flat(List.of(), Map.of(), List.of(person(1, Role.FREE), person(2, Role.FREE)));
        Cell origin = new Cell(6, 6);
        Cell approach = BuildingType.CABIN.layout(origin, 0).approach();
        world.schedule(1, new WorldCommand.SetTerrain(approach.x(), approach.y(), Terrain.WATER));
        world.advanceTicks(1);
        WorldSnapshot before = world.snapshot();
        Colony colony = world.colony();
        assertEquals(approach, colony.preview(BuildingType.CABIN, origin, 0).problem());
        assertThrows(
                IllegalArgumentException.class, () -> colony.place(BuildingType.CABIN, origin, 0));
        assertEquals(before, world.snapshot());
        assertTrue(colony.preview(BuildingType.CABIN, origin, 1).valid());
        assertEquals(approach, colony.preview(BuildingType.DEPOT, approach, 3).problem());
    }

    private static Colonist person(long id, Role role) {
        return new Colonist(id, "Colono " + id, new Cell((int) id, 1), role, 0, Job.IDLE);
    }

    private static WorldState flat(
            List<Building> buildings, Map<Cell, Integer> piles, List<Colonist> settlers) {
        return flat(buildings, piles, settlers, Map.of());
    }

    private static WorldState flat(
            List<Building> buildings,
            Map<Cell, Integer> piles,
            List<Colonist> settlers,
            Map<Cell, Tree> trees) {
        var colony = new ColonySnapshot(trees, Map.of(), woodPiles(piles),
                Map.of(OUTDOOR, Stockpile.WOOD), buildings, settlers);
        var terrain = new MapSnapshot(18, 14, Collections.nCopies(18 * 14, Terrain.GRASS));
        return WorldState.restore(
                new WorldSnapshot("Prueba", 0, 5, 42, 42, 1, terrain, List.of(), colony));
    }

    private static Map<Cell, ItemStack> woodPiles(Map<Cell, Integer> piles) {
        Map<Cell, ItemStack> typed = new TreeMap<>();
        piles.forEach((cell, units) -> typed.put(cell, new ItemStack(Resource.WOOD, units)));
        return typed;
    }
}
