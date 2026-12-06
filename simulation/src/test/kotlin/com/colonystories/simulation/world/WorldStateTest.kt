package com.colonystories.simulation.world

import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldState.Companion.create
import com.colonystories.simulation.world.WorldState.Companion.restore
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable

internal class WorldStateTest {
    @Test
    fun sameSeedAndOrderedCommandsProduceTheSameWorld() {
        val first = create("Colonia", 8, 8, 1234)
        val second = create("Colonia", 8, 8, 1234)
        for (world in listOf(first, second)) {
            world.schedule(3, SetTerrain(1, 1, Terrain.SOIL))
            world.schedule(3, SetTerrain(1, 1, Terrain.STONE))
            world.advanceTicks(20)
        }
        assertEquals(first.snapshot(), second.snapshot())
        assertEquals(Terrain.STONE, first.snapshot().map.terrainAt(1, 1))
        assertEquals(emptyList<ScheduledCommand>(), first.snapshot().pendingCommands)
    }

    @Test
    fun snapshotsKeepTheirOwnMapAndCommandQueue() {
        val world = create("Colonia", 3, 3, 4)
        world.schedule(1, SetTerrain(1, 1, Terrain.WATER))
        val before = world.snapshot()
        world.advanceTicks(1)
        assertEquals(Terrain.SOIL, before.map.terrainAt(1, 1))
        assertEquals(1, before.pendingCommands.size)
        assertEquals(Terrain.WATER, world.snapshot().map.terrainAt(1, 1))
        assertThrows<UnsupportedOperationException>(
            UnsupportedOperationException::class.java,
            Executable { (before.map.terrain as MutableList<Terrain>)[0] = Terrain.WATER },
        )
        assertThrows<UnsupportedOperationException>(
            UnsupportedOperationException::class.java,
            Executable { (before.pendingCommands as MutableList<ScheduledCommand>).clear() },
        )

        val source: MutableList<Terrain> = ArrayList<Terrain>(listOf(Terrain.SOIL))
        val map = MapSnapshot(1, 1, source)
        source.set(0, Terrain.WATER)
        assertEquals(Terrain.SOIL, map.terrainAt(0, 0))
    }

    @Test
    fun restoringContinuesRandomnessIdsAndScheduledCommands() {
        val original = create("Colonia", 5, 5, -123)
        original.allocateEntityId()
        original.nextRandomInt(100)
        original.schedule(12, SetTerrain(0, 0, Terrain.SAND))
        original.advanceTicks(7)
        val restored = restore(original.snapshot())

        assertEquals(original.allocateEntityId(), restored.allocateEntityId())
        for (i in 0..99) {
            assertEquals(original.nextRandomInt(1000), restored.nextRandomInt(1000))
        }
        original.advanceTicks(10)
        restored.advanceTicks(10)
        assertEquals(original.snapshot(), restored.snapshot())
    }

    @Test
    fun invalidCommandsAndTicksDoNotPartiallyChangeTheWorld() {
        val world = create("Colonia", 4, 4, 2)
        world.advanceTicks(2)
        val before = world.snapshot()
        assertThrows<IllegalArgumentException>(
            IllegalArgumentException::class.java,
            Executable { world.schedule(2, SetTerrain(0, 0, Terrain.SOIL)) },
        )
        assertThrows<IllegalArgumentException>(
            IllegalArgumentException::class.java,
            Executable { world.schedule(3, SetTerrain(4, 0, Terrain.SOIL)) },
        )
        assertThrows<IllegalArgumentException>(
            IllegalArgumentException::class.java,
            Executable { world.advanceTicks(-1) },
        )
        assertThrows<ArithmeticException>(
            ArithmeticException::class.java,
            Executable { world.advanceTicks(Long.MAX_VALUE) },
        )
        assertEquals(before, world.snapshot())
    }

    @Test
    fun differentSeedsProduceDifferentTerrain() {
        val first = create("Colonia", 16, 16, 1).snapshot()
        val second = create("Colonia", 16, 16, 2).snapshot()
        assertNotEquals(first.map, second.map)
    }
}
