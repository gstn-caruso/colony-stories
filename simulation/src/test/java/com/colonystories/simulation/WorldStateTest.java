package com.colonystories.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorldStateTest {
    @Test
    void sameSeedAndOrderedCommandsProduceTheSameWorld() {
        WorldState first = WorldState.create("Colonia", 8, 8, 1234);
        WorldState second = WorldState.create("Colonia", 8, 8, 1234);
        for (WorldState world : List.of(first, second)) {
            world.schedule(3, new WorldCommand.SetTerrain(1, 1, Terrain.SOIL));
            world.schedule(3, new WorldCommand.SetTerrain(1, 1, Terrain.STONE));
            world.advanceTicks(20);
        }
        assertEquals(first.snapshot(), second.snapshot());
        assertEquals(Terrain.STONE, first.snapshot().map().terrainAt(1, 1));
        assertEquals(List.of(), first.snapshot().pendingCommands());
    }

    @Test
    void snapshotsKeepTheirOwnMapAndCommandQueue() {
        WorldState world = WorldState.create("Colonia", 3, 3, 4);
        world.schedule(1, new WorldCommand.SetTerrain(1, 1, Terrain.WATER));
        WorldSnapshot before = world.snapshot();
        world.advanceTicks(1);
        assertEquals(Terrain.SOIL, before.map().terrainAt(1, 1));
        assertEquals(1, before.pendingCommands().size());
        assertEquals(Terrain.WATER, world.snapshot().map().terrainAt(1, 1));
        assertThrows(UnsupportedOperationException.class,
                () -> before.map().terrain().set(0, Terrain.WATER));
        assertThrows(UnsupportedOperationException.class, () -> before.pendingCommands().clear());

        List<Terrain> source = new ArrayList<>(List.of(Terrain.SOIL));
        MapSnapshot map = new MapSnapshot(1, 1, source);
        source.set(0, Terrain.WATER);
        assertEquals(Terrain.SOIL, map.terrainAt(0, 0));
    }

    @Test
    void restoringContinuesRandomnessIdsAndScheduledCommands() {
        WorldState original = WorldState.create("Colonia", 5, 5, -123);
        original.allocateEntityId();
        original.nextRandomInt(100);
        original.schedule(12, new WorldCommand.SetTerrain(0, 0, Terrain.SAND));
        original.advanceTicks(7);
        WorldState restored = WorldState.restore(original.snapshot());

        assertEquals(original.allocateEntityId(), restored.allocateEntityId());
        for (int i = 0; i < 100; i++) {
            assertEquals(original.nextRandomInt(1000), restored.nextRandomInt(1000));
        }
        original.advanceTicks(10);
        restored.advanceTicks(10);
        assertEquals(original.snapshot(), restored.snapshot());
    }

    @Test
    void invalidCommandsAndTicksDoNotPartiallyChangeTheWorld() {
        WorldState world = WorldState.create("Colonia", 4, 4, 2);
        world.advanceTicks(2);
        WorldSnapshot before = world.snapshot();
        assertThrows(IllegalArgumentException.class,
                () -> world.schedule(2, new WorldCommand.SetTerrain(0, 0, Terrain.SOIL)));
        assertThrows(IllegalArgumentException.class,
                () -> world.schedule(3, new WorldCommand.SetTerrain(4, 0, Terrain.SOIL)));
        assertThrows(IllegalArgumentException.class, () -> world.advanceTicks(-1));
        assertThrows(ArithmeticException.class, () -> world.advanceTicks(Long.MAX_VALUE));
        assertEquals(before, world.snapshot());
    }

    @Test
    void differentSeedsProduceDifferentTerrain() {
        WorldSnapshot first = WorldState.create("Colonia", 16, 16, 1).snapshot();
        WorldSnapshot second = WorldState.create("Colonia", 16, 16, 2).snapshot();
        assertNotEquals(first.map(), second.map());
    }
}
