package com.colonystories.simulation;

import com.colonystories.economy.internal.Bush;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;

import static com.colonystories.simulation.ColonySnapshot.*;
import static org.junit.jupiter.api.Assertions.*;

import com.colonystories.simulation.ColonySnapshot.*;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ColonyFoodTest {
    private static final Cell BUSH = new Cell(8, 2);
    private static final Cell FOOD = new Cell(8, 5);

    @Test
    void markedBushIsHarvestedOnceAndOnlyFoodStorageReceivesTheLooseRations() {
        Cell woodStockpile = new Cell(5, 2);
        Cell foodStockpile = new Cell(6, 2);
        Cell looseWood = new Cell(9, 2);
        WorldState world = flat(Map.of(BUSH, new Bush(false, 5)),
                Map.of(looseWood, new ItemStack(Resource.WOOD, 3)),
                worker(1, Role.GATHER, 0), worker(2, Role.HAUL, 0));
        Colony colony = world.colony();
        assertTrue(colony.addStockpile(woodStockpile, Stockpile.WOOD));
        assertTrue(colony.addStockpile(foodStockpile, Stockpile.FOOD));
        assertTrue(colony.markBush(BUSH, true));

        world.advanceTicks(80);

        assertFalse(colony.snapshot().bushes().containsKey(BUSH));
        assertEquals(Map.of(woodStockpile, new ItemStack(Resource.WOOD, 3),
                foodStockpile, new ItemStack(Resource.FOOD, 5)), colony.snapshot().piles());
    }

    @Test
    void twoHungryColonistsCanClaimTheLastRationOnlyOnce() {
        WorldState world = flat(Map.of(), Map.of(FOOD, new ItemStack(Resource.FOOD, 1)),
                worker(1, Role.FREE, HUNGER_CRITICAL - 1),
                worker(2, Role.FREE, HUNGER_CRITICAL - 1));
        world.advanceTicks(1);

        assertEquals(1, world.snapshot().colony().colonists().stream()
                .filter(person -> person.job().action() == Action.EAT).count());
        assertEquals(1, world.snapshot().colony().unitsAt(FOOD, Resource.FOOD));

        world.advanceTicks(20);

        var colony = world.snapshot().colony();
        assertEquals(0, colony.unitsAt(FOOD, Resource.FOOD));
        assertEquals(1, colony.colonists().stream()
                .filter(person -> person.hunger() < HUNGER_CRITICAL).count());
        var stillHungry = colony.colonists().stream().filter(person -> person.hunger() >= HUNGER_CRITICAL)
                .findFirst().orElseThrow();
        assertTrue(world.colony().activity(stillHungry).contains("comida accesible"));
    }

    @Test
    void hungerPausesAnActiveHarvestAndResumesItAfterEating() {
        Job harvest = new Job(Action.HARVEST, 0, null, BUSH, 0);
        WorldState world = flat(Map.of(BUSH, new Bush(true, 2)),
                Map.of(FOOD, new ItemStack(Resource.FOOD, 1)),
                worker(1, Role.GATHER, HUNGER_CRITICAL - 1).assign(harvest),
                worker(2, Role.HAUL, 0));
        world.advanceTicks(1);
        Colonist eating = world.snapshot().colony().colonists().getFirst();
        assertEquals(Action.EAT, eating.job().action());
        assertEquals(harvest, eating.pausedJob());
        assertEquals(1, world.snapshot().colony().unitsAt(FOOD, Resource.FOOD));

        world.advanceTicks(40);

        var colony = world.snapshot().colony();
        assertEquals(Job.IDLE, colony.colonists().getFirst().pausedJob());
        assertEquals(2, colony.unitsAt(BUSH, Resource.FOOD));
        assertEquals(0, colony.unitsAt(FOOD, Resource.FOOD));
    }

    @Test
    void aStarvingCollectorKeepsWorkingAndCanEatTheFoodTheyHarvest() {
        WorldState world = flat(Map.of(BUSH, new Bush(true, 2)), Map.of(),
                worker(1, Role.GATHER, MAX_HUNGER - 1), worker(2, Role.HAUL, 0));
        world.advanceTicks(1);
        var collector = world.snapshot().colony().colonists().getFirst();
        assertEquals(Action.HARVEST, collector.job().action());
        assertTrue(collector.health() < MAX_HEALTH);

        world.advanceTicks(30);

        var colony = world.snapshot().colony();
        assertTrue(colony.colonists().getFirst().hunger() < HUNGER_CRITICAL);
        assertEquals(1, colony.unitsAt(BUSH, Resource.FOOD));
    }

    @Test
    void aNewPlanReleasesAFoodDropInsideItsFootprintWithoutLosingTheCargo() {
        Cell origin = new Cell(7, 2);
        Job drop = new Job(Action.DELIVER, 0, null, origin, 2, Resource.FOOD);
        Colonist carrier = worker(1, Role.HAUL, 0).carry(Resource.FOOD, 2, drop);
        WorldState world = flat(Map.of(), Map.of(), carrier, worker(2, Role.GATHER, 0));
        Colony colony = world.colony();

        colony.place(BuildingType.CABIN, origin, 0);

        var released = colony.snapshot().colonists().getFirst();
        assertEquals(Job.IDLE, released.job());
        assertEquals(2, released.cargo());
        world.advanceTicks(20);
        assertTrue(BuildingType.CABIN.layout(origin, 0).footprint().stream()
                .noneMatch(colony.snapshot().piles()::containsKey));
        assertEquals(2, colony.snapshot().piles().values().stream().mapToInt(ItemStack::units).sum());
    }

    @Test
    void losingTheRouteToAReservedMealLeavesTheRationForOthers() {
        WorldState world = flat(Map.of(), Map.of(FOOD, new ItemStack(Resource.FOOD, 1)),
                worker(1, Role.FREE, HUNGER_CRITICAL - 1), worker(2, Role.FREE, 0));
        world.advanceTicks(1);
        assertEquals(Action.EAT, world.snapshot().colony().colonists().getFirst().job().action());
        world.schedule(2, new WorldCommand.SetTerrain(FOOD.x(), FOOD.y(), Terrain.WATER));
        world.advanceTicks(3);
        assertEquals(Job.IDLE, world.snapshot().colony().colonists().getFirst().job());
        assertEquals(1, world.snapshot().colony().unitsAt(FOOD, Resource.FOOD));

        world.schedule(5, new WorldCommand.SetTerrain(FOOD.x(), FOOD.y(), Terrain.GRASS));
        world.advanceTicks(20);

        assertTrue(world.snapshot().colony().colonists().getFirst().hunger() < HUNGER_CRITICAL);
        assertEquals(0, world.snapshot().colony().unitsAt(FOOD, Resource.FOOD));
    }

    private static Colonist worker(int id, Role role, int hunger) {
        return new Colonist(id, "Colono " + id, new Cell(id, 2), role,
                null, 0, Job.IDLE, hunger, MAX_HEALTH, Job.IDLE);
    }

    private static WorldState flat(Map<Cell, Bush> bushes, Map<Cell, ItemStack> piles, Colonist... people) {
        var map = new MapSnapshot(12, 8, Collections.nCopies(96, Terrain.GRASS));
        var colony = new ColonySnapshot(Map.of(), bushes, piles, Map.of(), List.of(), List.of(people));
        return WorldState.restore(new WorldSnapshot("Comida", 0, 3, 42, 42, 1, map, List.of(), colony));
    }
}
