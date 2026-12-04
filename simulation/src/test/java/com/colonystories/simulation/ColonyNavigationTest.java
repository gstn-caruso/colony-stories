package com.colonystories.simulation;

import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.simulation.ColonySnapshot.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.colonystories.simulation.ColonySnapshot.*;
import static org.junit.jupiter.api.Assertions.*;

class ColonyNavigationTest {
    private static final Cell START = new Cell(1, 2);
    private static final Cell GOAL = new Cell(5, 2);

    @Test
    void takesTheFasterGrassDetourAndBreaksTiesByRemainingDistanceThenDiscovery() {
        WorldMap map = new WorldMap(8, 6, Terrain.GRASS);
        map.setTerrain(2, 2, Terrain.SAND);
        map.setTerrain(3, 2, Terrain.STONE);
        map.setTerrain(4, 2, Terrain.SAND);
        WorldState world = delivery(map, START, GOAL, List.of(), Map.of());

        world.advanceTicks(1);
        assertEquals(new Cell(1, 1), courier(world).position());
        assertEquals(List.of(new Cell(2, 1), new Cell(3, 1), new Cell(4, 1), new Cell(5, 1), GOAL),
                navigation(world).route());
        world.advanceTicks(5);
        assertEquals(GOAL, courier(world).position());
        assertEquals(4, courier(world).cargo());
        world.advanceTicks(1);
        assertEquals(4, world.colony().snapshot().unitsAt(GOAL, Resource.WOOD));
        assertEquals(0, courier(world).cargo());
        assertEquals(Job.IDLE, courier(world).job());
        assertTrue(world.colony().snapshot().navigation().isEmpty());
    }

    @Test
    void comparesJobsByTravelTimeFromTheSameOrigin() {
        WorldMap map = new WorldMap(8, 6, Terrain.WATER);
        Cell nearButSlow = new Cell(3, 2);
        Cell furtherButFast = new Cell(1, 5);
        map.setTerrain(1, 2, Terrain.GRASS);
        map.setTerrain(2, 2, Terrain.SAND);
        map.setTerrain(3, 2, Terrain.STONE);
        for (int y = 3; y <= 5; y++) map.setTerrain(1, y, Terrain.GRASS);
        WorldState world = fixture(map, new Colonist(1, "Alba", START, Role.HAUL, 4, Job.IDLE),
                Map.of(), Map.of(nearButSlow, Stockpile.WOOD, furtherButFast, Stockpile.WOOD),
                List.of(), Map.of(), Map.of());

        world.advanceTicks(1);
        assertEquals(furtherButFast, courier(world).job().destination());
        assertEquals(new Cell(1, 3), courier(world).position());
    }

    @Test
    void anOnlySlowStepTakesTwoTicksAndOpeningItsDoorAddsOne() {
        for (Terrain slow : List.of(Terrain.SAND, Terrain.STONE)) {
            for (DoorState doorState : List.of(DoorState.HELD_OPEN, DoorState.CLOSED)) {
                WorldMap map = corridor(8);
                Cell door = START.plus(1, 0);
                map.setTerrain(door.x(), door.y(), slow);
                WorldState world = delivery(map, START, GOAL, List.of(door(door)), Map.of(3L, doorState));

                if (doorState == DoorState.CLOSED) {
                    assertFalse(world.colony().walkable(door));
                    world.advanceTicks(1);
                    assertEquals(START, courier(world).position());
                    assertEquals(DoorState.AUTO_OPEN, world.colony().snapshot().doors().get(3L));
                }
                assertTrue(world.colony().walkable(door));
                world.advanceTicks(1);
                assertEquals(START, courier(world).position());
                assertEquals(1, navigation(world).stepTicks());
                world.advanceTicks(1);
                assertEquals(door, courier(world).position());
                world.advanceTicks(1);
                assertEquals(door.plus(1, 0), courier(world).position());
                assertEquals(doorState == DoorState.HELD_OPEN, world.colony().walkable(door));
            }
        }
    }

    @Test
    void changingADoorsEffectiveStateReplansTheDeliveryThroughTheCheapestPassage() {
        for (boolean reopen : List.of(false, true)) {
            WorldMap map = new WorldMap(11, 6, Terrain.WATER);
            Cell start = new Cell(0, 3);
            Cell fork = new Cell(1, 3);
            Cell door = new Cell(7, 3);
            Cell goal = new Cell(9, 3);
            for (int x = 0; x <= 9; x++) map.setTerrain(x, 3, Terrain.GRASS);
            for (int x = 1; x <= 9; x++) map.setTerrain(x, 1, Terrain.GRASS);
            map.setTerrain(1, 2, Terrain.GRASS);
            map.setTerrain(9, 2, Terrain.GRASS);
            for (int x = 3; x <= 6; x++) map.setTerrain(x, 3, Terrain.SAND);
            DoorState initial = reopen ? DoorState.CLOSED : DoorState.HELD_OPEN;
            WorldState world = delivery(map, start, goal, List.of(door(door)), Map.of(3L, initial));

            world.advanceTicks(1);
            assertEquals(fork, courier(world).position());
            assertEquals(reopen ? fork.plus(0, -1) : fork.plus(1, 0), navigation(world).route().getFirst());

            assertTrue(world.colony().setDoorOpen(3, reopen));
            world.advanceTicks(1);
            assertEquals(reopen ? fork.plus(1, 0) : fork.plus(0, -1), courier(world).position());
            assertEquals(4, courier(world).cargo());
            assertEquals(Action.DELIVER, courier(world).job().action());
            world.advanceTicks(20);
            assertEquals(4, world.colony().snapshot().unitsAt(goal, Resource.WOOD));
        }
    }

    @Test
    void blockingTheCurrentSlowStepReplansWithoutConsumingCargo() {
        WorldMap map = new WorldMap(8, 6, Terrain.GRASS);
        Cell slow = START.plus(1, 0);
        map.setTerrain(slow.x(), slow.y(), Terrain.STONE);
        WorldState world = delivery(map, START, GOAL, List.of(), Map.of());
        world.schedule(2, new WorldCommand.SetTerrain(slow.x(), slow.y(), Terrain.WATER));
        world.schedule(3, new WorldCommand.SetTerrain(slow.x(), slow.y(), Terrain.GRASS));

        world.advanceTicks(1);
        assertEquals(slow, navigation(world).route().getFirst());
        assertEquals(1, navigation(world).stepTicks());
        world.advanceTicks(1);
        assertEquals(START.plus(0, -1), courier(world).position());
        world.advanceTicks(1);
        assertEquals(START.plus(1, -1), courier(world).position());
        assertEquals(4, courier(world).cargo());
        assertEquals(Action.DELIVER, courier(world).job().action());
        world.advanceTicks(5);
        assertEquals(4, world.colony().snapshot().unitsAt(GOAL, Resource.WOOD));
    }

    @Test
    void finishingAndDismantlingAWallUpdateAnInFlightDelivery() {
        WorldMap map = new WorldMap(10, 6, Terrain.GRASS);
        Cell goal = new Cell(8, 2);
        Cell wall = new Cell(5, 2);
        Cell stand = wall.plus(0, 1);
        Building plan = new Building(3, BuildingType.WALL, wall, 0, false, 1, 3, FULL_CONDITION);
        Colonist carrier = new Colonist(1, "Alba", START, Role.HAUL, 4, new Job(Action.DELIVER, 0, null, goal, 4));
        Colonist builder = new Colonist(2, "Bruno", stand, Role.BUILD, 0, new Job(Action.WORK, 3, null, stand, 0));
        var colony = new ColonySnapshot(Map.of(), Map.of(), Map.of(), Map.of(goal, Stockpile.WOOD),
                List.of(plan), List.of(carrier, builder));
        WorldState world = WorldState.restore(new WorldSnapshot("Obras y rutas", 0, 4, 42, 42, 1,
                map.snapshot(), List.of(), colony));

        world.advanceTicks(1);
        assertTrue(world.colony().buildingAt(wall).complete());
        assertFalse(world.colony().walkable(wall));
        assertEquals(START.plus(1, 0), courier(world).position());
        assertTrue(world.colony().snapshot().navigation().isEmpty());

        assertTrue(world.colony().designateDismantling(3));
        world.advanceTicks(1);
        assertFalse(navigation(world).route().contains(wall));
        world.advanceTicks(1);
        assertNull(world.colony().buildingAt(wall));
        world.advanceTicks(1);
        assertEquals(wall, courier(world).position());
        assertEquals(4, courier(world).cargo());
        world.advanceTicks(4);
        assertEquals(0, courier(world).cargo());
        assertEquals(4, courier(world).experienceIn(Role.HAUL));
        assertTrue(world.colony().snapshot().unitsAt(goal, Resource.WOOD) >= 4);
    }

    @Test
    void pendingPickupKeepsReservationsUntilFailureAndThenCanBeClaimedAgain() {
        Cell pile = new Cell(310, 2);
        Cell storage = new Cell(314, 2);
        Job job = new Job(Action.PICK_UP, 0, pile, storage, 4);
        WorldState world = pickup(pile, storage, Map.of());

        world.advanceTicks(1);
        assertEquals(256, navigation(world).search().stream().filter(NavigationSnapshot.Visit::explored).count());
        assertEquals(START, courier(world).position());
        assertEquals(job, courier(world).job());

        world.schedule(2, new WorldCommand.SetTerrain(270, 2, Terrain.WATER));
        world.advanceTicks(1);
        assertEquals(job, courier(world).job());
        world.advanceTicks(1);
        assertEquals(Job.IDLE, courier(world).job());
        assertTrue(world.colony().snapshot().navigation().isEmpty());
        assertEquals(4, world.colony().snapshot().unitsAt(pile, Resource.WOOD));

        world.schedule(4, new WorldCommand.SetTerrain(270, 2, Terrain.GRASS));
        world.advanceTicks(1);
        assertEquals(Action.PICK_UP, courier(world).job().action());
        assertEquals(4, courier(world).job().units());
        assertFalse(navigation(world).search().isEmpty());
    }

    @Test
    void changingProfessionReleasesAReservationAndClosingAQuotaKeepsWorkInFlight() {
        Cell pile = new Cell(310, 2);
        Cell storage = new Cell(314, 2);
        WorldState manual = pickup(pile, storage, Map.of());
        manual.advanceTicks(1);
        assertTrue(manual.colony().assign(1, Role.FARM));
        assertEquals(Job.IDLE, courier(manual).job());
        assertTrue(manual.colony().snapshot().navigation().isEmpty());
        assertEquals(4, manual.colony().snapshot().unitsAt(pile, Resource.WOOD));

        WorldState quota = pickup(pile, storage, Map.of(Role.HAUL, 1));
        quota.advanceTicks(1);
        Job active = courier(quota).job();
        var pending = navigation(quota);
        assertTrue(quota.colony().setProfessionSlots(Role.HAUL, 0));
        assertEquals(Role.FREE, courier(quota).role());
        assertEquals(active, courier(quota).job());
        assertEquals(pending, navigation(quota));
        quota.advanceTicks(318);
        assertEquals(4, quota.colony().snapshot().unitsAt(storage, Resource.WOOD));
    }

    @Test
    void eatingInterruptsTheSearchAndRestartsTheStillValidPickup() {
        Cell pile = new Cell(310, 2);
        Cell storage = new Cell(314, 2);
        Cell food = START.plus(1, 0);
        Job job = new Job(Action.PICK_UP, 0, pile, storage, 4);
        Colonist hungry = new Colonist(1, "Alba", START, Role.HAUL, null, 0, job,
                HUNGER_CRITICAL - 2, MAX_HEALTH, Job.IDLE);
        WorldState world = fixture(corridor(320), hungry,
                Map.of(pile, new ItemStack(Resource.WOOD, 4), food, new ItemStack(Resource.FOOD, 1)),
                Map.of(storage, Stockpile.WOOD), List.of(), Map.of(), Map.of());

        world.advanceTicks(1);
        assertEquals(job, courier(world).job());
        assertFalse(navigation(world).search().isEmpty());
        world.advanceTicks(1);
        assertEquals(Action.EAT, courier(world).job().action());
        assertEquals(job, courier(world).pausedJob());
        assertEquals(food, courier(world).position());
        assertTrue(world.colony().snapshot().navigation().isEmpty());
        world.advanceTicks(1);
        assertEquals(job, courier(world).job());
        assertEquals(Job.IDLE, courier(world).pausedJob());
        world.advanceTicks(1);
        assertEquals(food, navigation(world).search().getFirst().cell());
        assertEquals(4, world.colony().snapshot().unitsAt(pile, Resource.WOOD));
    }

    private static WorldMap corridor(int width) {
        WorldMap map = new WorldMap(width, 6, Terrain.WATER);
        for (int x = 0; x < width; x++) map.setTerrain(x, 2, Terrain.GRASS);
        return map;
    }

    private static Building door(Cell cell) {
        return new Building(3, BuildingType.DOOR, cell, 0, true, 0, 0, FULL_CONDITION);
    }

    private static WorldState delivery(WorldMap map, Cell start, Cell goal, List<Building> buildings,
            Map<Long, DoorState> doors) {
        var colonist = new Colonist(1, "Alba", start, Role.HAUL, 4, new Job(Action.DELIVER, 0, null, goal, 4));
        return fixture(map, colonist, Map.of(), Map.of(goal, Stockpile.WOOD), buildings, doors, Map.of());
    }

    private static WorldState pickup(Cell pile, Cell storage, Map<Role, Integer> slots) {
        var colonist = new Colonist(1, "Alba", START, Role.HAUL, 0, new Job(Action.PICK_UP, 0, pile, storage, 4));
        return fixture(corridor(320), colonist, Map.of(pile, new ItemStack(Resource.WOOD, 4)),
                Map.of(storage, Stockpile.WOOD), List.of(), Map.of(), slots);
    }

    private static WorldState fixture(WorldMap map, Colonist first, Map<Cell, ItemStack> piles,
            Map<Cell, Stockpile> zones, List<Building> buildings, Map<Long, DoorState> doors, Map<Role, Integer> slots) {
        var other = new Colonist(2, "Bruno", new Cell(0, 5), Role.FREE, 0, Job.IDLE);
        var colony = new ColonySnapshot(Map.of(), Map.of(), piles, zones, buildings, List.of(first, other),
                Map.of(), slots, Map.of(), doors, Map.of(), List.of());
        return WorldState.restore(new WorldSnapshot("Rutas", 0, 4, 42, 42, 1, map.snapshot(), List.of(), colony));
    }

    private static Colonist courier(WorldState world) {
        return world.colony().snapshot().colonists().getFirst();
    }

    private static NavigationSnapshot navigation(WorldState world) {
        return world.colony().snapshot().navigation().get(1L);
    }
}
