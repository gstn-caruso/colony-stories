package com.colonystories.simulation;

import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.economy.internal.Tree;
import com.colonystories.simulation.ColonySnapshot.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ColonyIntentionsTest {
    private static final long MATCHING_INTERESTS_SEED = 3100;
    private static final Cell START = new Cell(2, 2);
    private static final Cell TREE = new Cell(4, 2);
    private static final Cell CROP = new Cell(7, 3);
    private static final Cell SOURCE = new Cell(4, 4);
    private static final Cell STORAGE = new Cell(9, 4);

    @Test
    void matchingInterestsAndOpportunitiesCanProduceDifferentIntentions() {
        Colonist alba = colonist(1, Role.LUMBER);
        Colonist bruno = colonist(2, Role.LUMBER);
        assertEquals(alba.professionInterests(MATCHING_INTERESTS_SEED), bruno.professionInterests(MATCHING_INTERESTS_SEED));
        assertEquals(1, alba.boldness(MATCHING_INTERESTS_SEED));
        assertEquals(3, bruno.boldness(MATCHING_INTERESTS_SEED));
        WorldState world = world(List.of(alba, bruno), Map.of(TREE, new Tree(true, 0),
                new Cell(4, 5), new Tree(true, 0)), Map.of(), Map.of(), readyCrop());

        world.advanceTicks(1);

        ColonySnapshot colony = world.snapshot().colony();
        assertEquals(2, colony.occupiedSlots(Role.LUMBER));
        assertEquals(Action.CHOP, colony.colonists().getFirst().job().action());
        assertEquals(JobReason.OWN_PROFESSION, colony.colonists().getFirst().job().reason());
        Colonist choosingTheCrop = colony.colonists().getLast();
        assertEquals(Action.HARVEST, choosingTheCrop.job().action());
        assertEquals(JobReason.PREFERRED_WORK, choosingTheCrop.job().reason());
        assertTrue(world.colony().activity(choosingTheCrop).contains("Prefirió cosechar porque le atraía más"));
    }

    @Test
    void cropReadinessChangesOpportunitiesWithoutChangingTheRule() {
        Colonist bruno = colonist(2, Role.LUMBER);
        var people = List.of(colonist(1, Role.LUMBER), bruno);
        var trees = Map.of(TREE, new Tree(true, 0), new Cell(4, 5), new Tree(true, 0));
        var growing = Map.of(CROP, FoodPlot.start(FoodPlot.Kind.VEGETABLE));
        WorldState beforeHarvest = world(people, trees, Map.of(), Map.of(), growing);
        WorldState atHarvest = world(people, trees, Map.of(), Map.of(), readyCrop());

        beforeHarvest.advanceTicks(1);
        atHarvest.advanceTicks(1);

        assertEquals(Action.CHOP, beforeHarvest.snapshot().colony().colonists().getLast().job().action());
        assertEquals(Action.HARVEST, atHarvest.snapshot().colony().colonists().getLast().job().action());
    }

    @Test
    void freeColonistsBreakInterestTiesByExperienceDistanceAndProfessionOrder() {
        // Both Agricultura and Transporte are equally appealing in this seed.
        var experienced = new Colonist(1, "Alba", START, Role.FREE, null, 0, Job.IDLE, 0, 100, Job.IDLE,
                Map.of(Role.FARM, 1));
        assertEquals(Action.HARVEST, firstChoice(experienced, SOURCE));
        assertEquals(Action.PICK_UP, firstChoice(colonist(1, Role.FREE), SOURCE));
        assertEquals(Action.HARVEST, firstChoice(colonist(1, Role.FREE), CROP.plus(1, -1)));
    }

    @Test
    void aTransportOutcomeCountsOnceAndABlockedDeliveryKeepsTheCargo() {
        for (boolean blockDelivery : List.of(false, true)) {
            WorldState world = world(List.of(colonist(1, Role.LUMBER), colonist(2, Role.FREE)), Map.of(),
                    Map.of(SOURCE, new ItemStack(Resource.WOOD, 4)), Map.of(STORAGE, Stockpile.WOOD), Map.of());
            world.advanceTicks(1);
            assertEquals(Action.PICK_UP, first(world).job().action());
            assertEquals(JobReason.HELPING, first(world).job().reason());

            world.advanceTicks(4);
            assertEquals(Action.DELIVER, first(world).job().action());
            assertEquals(JobReason.HELPING, first(world).job().reason());
            assertEquals(1, first(world).boldness(MATCHING_INTERESTS_SEED));
            assertEquals(4, first(world).cargo());
            if (blockDelivery) {
                world.schedule(6, new WorldCommand.SetTerrain(STORAGE.x(), STORAGE.y(), Terrain.WATER));
                world.advanceTicks(1);
                assertEquals(Job.IDLE, first(world).job());
                assertEquals(4, first(world).cargo());
                assertEquals(0, first(world).boldness(MATCHING_INTERESTS_SEED));
            }

            world.advanceTicks(20);
            ColonySnapshot colony = world.snapshot().colony();
            assertEquals(blockDelivery ? 0 : 2, first(world).boldness(MATCHING_INTERESTS_SEED));
            assertEquals(blockDelivery ? 0 : 4, colony.unitsAt(STORAGE, Resource.WOOD));
            assertEquals(4, colony.piles().values().stream().mapToInt(ItemStack::units).sum());
            assertEquals(0, first(world).cargo());
        }
    }

    private static Action firstChoice(Colonist person, Cell source) {
        WorldState world = world(List.of(person, colonist(2, Role.FREE)), Map.of(),
                Map.of(source, new ItemStack(Resource.WOOD, 4)), Map.of(STORAGE, Stockpile.WOOD), readyCrop());
        world.advanceTicks(1);
        return first(world).job().action();
    }

    private static Colonist first(WorldState world) {
        return world.snapshot().colony().colonists().getFirst();
    }

    private static Colonist colonist(long id, Role role) {
        return new Colonist(id, "Colono " + id, START, role, 0, Job.IDLE);
    }

    private static Map<Cell, FoodPlot> readyCrop() {
        return Map.of(CROP, new FoodPlot(FoodPlot.Kind.VEGETABLE, 18, 32, 6));
    }

    private static WorldState world(List<Colonist> people, Map<Cell, Tree> trees, Map<Cell, ItemStack> piles,
            Map<Cell, Stockpile> stockpiles, Map<Cell, FoodPlot> plots) {
        var colony = new ColonySnapshot(trees, Map.of(), piles, stockpiles, List.of(), people,
                plots, people.stream().allMatch(p -> p.role() == Role.LUMBER) ? Map.of(Role.LUMBER, 2) : Map.of());
        var terrain = new MapSnapshot(12, 8, Collections.nCopies(96, Terrain.GRASS));
        return WorldState.restore(new WorldSnapshot("Intenciones", 0, 3, MATCHING_INTERESTS_SEED,
                MATCHING_INTERESTS_SEED, 1, terrain, List.of(), colony));
    }
}
