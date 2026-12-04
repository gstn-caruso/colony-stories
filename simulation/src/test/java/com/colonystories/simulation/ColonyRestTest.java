package com.colonystories.simulation;

import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.simulation.ColonySnapshot.*;

import static com.colonystories.simulation.ColonySnapshot.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ColonyRestTest {
    private static final Cell FIRST_START = new Cell(7, 2);
    private static final Cell SECOND_START = new Cell(8, 2);
    private static final Cell STOCKPILE = new Cell(3, 2);
    private static final Cell FOOD = new Cell(11, 2);
    private static final Building CABIN = new Building(4, BuildingType.CABIN, new Cell(6, 4), 0,
            true, 0, 0, FULL_CONDITION);
    private static final Job DELIVERY = new Job(Action.DELIVER, 0, null, STOCKPILE, 2);
    private static final int ALMOST_TIRED = FATIGUE_REST_THRESHOLD - 1;

    @Test
    void bothColonistsReserveDifferentBedsInTheNearestCabinAndRestToZero() {
        Building fartherCabin = new Building(3, BuildingType.CABIN, new Cell(0, 6), 0,
                true, 0, 0, FULL_CONDITION);
        WorldState world = flat(List.of(fartherCabin, CABIN), Map.of(), carrier(DELIVERY, 0, ALMOST_TIRED),
                resident(ALMOST_TIRED));
        world.advanceTicks(1);

        Colonist traveling = first(world);
        assertEquals(Action.REST, traveling.job().action());
        assertEquals(Action.REST, world.colony().snapshot().colonists().getLast().job().action());
        assertEquals(CABIN.id(), traveling.job().buildingId());
        assertEquals(CABIN.layout().inside(), world.colony().snapshot().colonists().stream()
                .map(person -> person.job().destination()).toList());
        assertEquals(DELIVERY, traveling.pausedJob());
        assertEquals(FATIGUE_REST_THRESHOLD, traveling.fatigue());
        assertEquals("Yendo a dormir", world.colony().activity(traveling));

        world.advanceTicks(2);
        Colonist inBed = first(world);
        assertEquals(inBed.job().destination(), inBed.position());
        assertEquals(FATIGUE_REST_THRESHOLD + 2, inBed.fatigue());
        assertEquals("Durmiendo", world.colony().activity(inBed));
        world.advanceTicks(1);
        assertEquals(inBed.fatigue() - REST_RECOVERY, first(world).fatigue());
        assertEquals(2, first(world).cargo());

        world.advanceTicks(Math.ceilDiv(inBed.fatigue(), REST_RECOVERY) - 1);
        Colonist awake = first(world);
        assertEquals(0, awake.fatigue());
        assertEquals(DELIVERY, awake.job());
        assertEquals(Job.IDLE, awake.pausedJob());
        assertEquals(2, awake.cargo());
        world.advanceTicks(10);
        assertEquals(2, world.colony().snapshot().unitsAt(STOCKPILE, Resource.WOOD));
    }

    @Test
    void aBlockedCabinLetsTheColonistFinishWorkAtMaximumFatigue() {
        WorldState world = flat(List.of(CABIN), Map.of(), carrier(DELIVERY, 0, MAX_FATIGUE - 1), resident(0));
        blockDoorAt(world, 1);
        world.advanceTicks(1);

        Colonist working = first(world);
        assertEquals(DELIVERY, working.job());
        assertEquals(MAX_FATIGUE, working.fatigue());
        assertTrue(world.colony().activity(working).contains("Sin cama accesible"));
        world.advanceTicks(4);
        assertEquals(2, world.colony().snapshot().unitsAt(STOCKPILE, Resource.WOOD));
        assertEquals(MAX_FATIGUE, first(world).fatigue());
    }

    @Test
    void criticalHungerTakesPriorityWhenBothNeedsReachTheirThresholds() {
        WorldState world = flat(List.of(CABIN), Map.of(FOOD, new ItemStack(Resource.FOOD, 1)),
                carrier(DELIVERY, HUNGER_CRITICAL - 1, ALMOST_TIRED), resident(0));
        world.advanceTicks(1);

        Colonist eating = first(world);
        assertEquals(Action.EAT, eating.job().action());
        assertEquals(DELIVERY, eating.pausedJob());
        assertEquals(2, eating.cargo());
    }

    @Test
    void aReachableMealInterruptsSleepAndKeepsTheOriginalDelivery() {
        WorldState world = flat(List.of(CABIN), Map.of(FOOD, new ItemStack(Resource.FOOD, 1)),
                carrier(DELIVERY, HUNGER_CRITICAL - 6, ALMOST_TIRED), resident(FATIGUE_REST_THRESHOLD - 6));
        world.advanceTicks(5);
        Colonist asleep = first(world);
        assertEquals(Action.REST, asleep.job().action());
        assertEquals(asleep.position(), asleep.job().destination());
        Cell otherBed = CABIN.layout().inside().getLast();
        world.schedule(6, new WorldCommand.SetTerrain(otherBed.x(), otherBed.y(), Terrain.WATER));

        world.advanceTicks(1);

        Colonist eating = first(world);
        assertEquals(Action.EAT, eating.job().action());
        assertEquals(DELIVERY, eating.pausedJob());
        assertEquals(asleep.fatigue() + 1, eating.fatigue());
        assertEquals(Resource.WOOD, eating.cargoType());
        assertEquals(2, eating.cargo());
        Colonist other = world.colony().snapshot().colonists().getLast();
        assertEquals(Action.REST, other.job().action());
        assertEquals(asleep.job().destination(), other.job().destination());

        world.advanceTicks(7);
        assertEquals(0, first(world).hunger());
        assertEquals(DELIVERY, first(world).job());
        assertEquals(2, first(world).cargo());
        assertEquals(0, world.colony().snapshot().unitsAt(FOOD, Resource.FOOD));
    }

    @Test
    void losingTheRouteToBedReleasesItAndResumesAReachableDelivery() {
        WorldState world = flat(List.of(CABIN), Map.of(), carrier(DELIVERY, 0, ALMOST_TIRED), resident(0));
        world.advanceTicks(1);
        assertEquals(Action.REST, first(world).job().action());
        blockDoorAt(world, 2);

        world.advanceTicks(1);

        Colonist diverted = first(world);
        assertEquals(DELIVERY, diverted.job());
        assertEquals(Job.IDLE, diverted.pausedJob());
        assertEquals(2, diverted.cargo());
        world.advanceTicks(6);
        assertEquals(2, world.colony().snapshot().unitsAt(STOCKPILE, Resource.WOOD));
    }

    @Test
    void cancelingPausedConstructionClearsTheDeliveryAndKeepsTheCargo() {
        Building site = new Building(3, BuildingType.DEPOT, new Cell(10, 4), 0,
                false, 0, 0, FULL_CONDITION);
        Job constructionDelivery = new Job(Action.DELIVER, site.id(), null, site.layout().inside().getFirst(), 2);
        WorldState world = flat(List.of(site, CABIN), Map.of(), carrier(constructionDelivery, 0, ALMOST_TIRED),
                resident(0));
        world.advanceTicks(1);
        Job rest = first(world).job();
        assertEquals(Action.REST, rest.action());
        assertEquals(constructionDelivery, first(world).pausedJob());

        assertTrue(world.colony().cancel(site.id()));

        assertEquals(rest, first(world).job());
        assertEquals(Job.IDLE, first(world).pausedJob());
        assertEquals(2, first(world).cargo());
        world.advanceTicks(2 + Math.ceilDiv(FATIGUE_REST_THRESHOLD + 2, REST_RECOVERY));
        assertEquals(Job.IDLE, first(world).job());
        assertEquals(0, first(world).fatigue());
        assertEquals(2, first(world).cargo());
        world.advanceTicks(10);
        assertEquals(2, world.colony().snapshot().unitsAt(STOCKPILE, Resource.WOOD));
    }

    @Test
    void anotherColonistCanFinishConstructionWhileADeliveryIsPaused() {
        BuildingType type = BuildingType.DEPOT;
        int suppliedWood = type.wood - 2;
        Building site = new Building(3, type, new Cell(10, 4), 0, false, suppliedWood,
                type.work * suppliedWood / type.wood, FULL_CONDITION);
        Cell stand = site.layout().inside().getFirst();
        Job constructionDelivery = new Job(Action.DELIVER, site.id(), null, stand, 2);
        var second = new Colonist(2, "Bruno", stand, Role.HAUL, Resource.WOOD, 2, Job.IDLE, 0,
                MAX_HEALTH, Job.IDLE);
        WorldState world = flat(List.of(site, CABIN), Map.of(), carrier(constructionDelivery, 0, ALMOST_TIRED),
                second);
        world.advanceTicks(1);
        assertEquals(constructionDelivery, first(world).pausedJob());
        assertEquals(type.wood, world.colony().buildingAt(stand).delivered());

        world.advanceTicks(2 + Math.ceilDiv(FATIGUE_REST_THRESHOLD + 2, REST_RECOVERY));

        assertTrue(world.colony().buildingAt(stand).complete());
        assertEquals(0, world.colony().buildingAt(stand).delivered());
        assertEquals(Job.IDLE, first(world).job());
        assertEquals(2, first(world).cargo());
    }

    private static Colonist carrier(Job job, int hunger, int fatigue) {
        return new Colonist(1, "Alba", FIRST_START, Role.HAUL, Resource.WOOD, 2, job, hunger,
                MAX_HEALTH, Job.IDLE, Map.of(), 0, fatigue);
    }

    private static Colonist resident(int fatigue) {
        Job move = new Job(Action.MOVE, 0, null, new Cell(8, 9), 0);
        return new Colonist(2, "Bruno", SECOND_START, Role.FREE, null, 0, move, 0,
                MAX_HEALTH, Job.IDLE, Map.of(), 0, fatigue);
    }

    private static WorldState flat(List<Building> buildings, Map<Cell, ItemStack> piles,
            Colonist first, Colonist second) {
        var map = new MapSnapshot(16, 12, Collections.nCopies(16 * 12, Terrain.GRASS));
        var colony = new ColonySnapshot(Map.of(), Map.of(), piles, Map.of(STOCKPILE, Stockpile.WOOD), buildings,
                List.of(first, second));
        return WorldState.restore(new WorldSnapshot("Descanso", 0, 5, 42, 42, 1, map, List.of(), colony));
    }

    private static Colonist first(WorldState world) {
        return world.colony().snapshot().colonists().getFirst();
    }

    private static void blockDoorAt(WorldState world, long tick) {
        Cell door = CABIN.layout().door();
        world.schedule(tick, new WorldCommand.SetTerrain(door.x(), door.y(), Terrain.WATER));
    }
}
