package com.colonystories.persistence.h2.colony.animals

import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.animals.HenSnapshot
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.DoorState
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import java.nio.file.Path
import java.sql.DriverManager
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class FlockPersistenceTest {
    @TempDir lateinit var directory: Path

    private val repository = H2SaveRepository()
    private val coop = finishedCoop(3, Cell(6, 5))
    private val stockpile = Cell(11, 4)

    @Test
    fun resumesAHenHalfwayThroughAStepWithAnotherEggWaitingForSpace() {
        val hens = listOf(
            HenSnapshot(10, Cell(3, 2), coop.id, hunger = 80, eatenToday = 1),
            HenSnapshot(11, Cell(9, 3), coop.id, hunger = 0, layingProgress = 4),
        )
        val depleted = Cell(6, 2)
        val world = WorldState.restore(fixture(listOf(coop), hens, mapOf(coop.id to 6), mapOf(depleted to 1)))
        world.advanceTicks(1)
        val journey = world.colony().snapshot().hens
        assertEquals(1, journey.first().navigation!!.stepProgress)
        assertEquals(HenSnapshot.Instinct.FORAGE, journey.first().instinct)
        assertTrue(journey.last().eggReady)

        val file = directory.resolve("ponedoras.mv.db")
        repository.save(file, world.snapshot())
        val recovered = WorldState.restore(repository.load(file))
        assertEquals(world.snapshot(), recovered.snapshot())
        repeat(2) {
            world.advanceTicks(1)
            recovered.advanceTicks(1)
            assertEquals(world.snapshot(), recovered.snapshot())
        }
        val nest = coop.layout().inside.first()
        assertEquals(6, world.colony().snapshot().foodPlots.getValue(nest).units)
        assertTrue(world.colony().snapshot().hens.last().eggReady)

        for (continuation in listOf(world, recovered)) {
            continuation.colony().assign(1, Role.FARM)
            continuation.colony().assign(2, Role.HAUL)
        }
        var sawOddEgg = false
        repeat(110) {
            world.advanceTicks(1)
            recovered.advanceTicks(1)
            assertEquals(world.snapshot(), recovered.snapshot())
            sawOddEgg = sawOddEgg || world.colony().snapshot().foodPlots.getValue(nest).units == 1
        }
        assertTrue(sawOddEgg)
        assertFalse(world.colony().snapshot().hens.last().eggReady)
        assertTrue(world.colony().snapshot().unitsAt(stockpile, Resource.FOOD) > 0)
    }

    private fun fixture(
        buildings: List<Building>,
        hens: List<HenSnapshot>,
        eggs: Map<Long, Int>,
        consumed: Map<Cell, Int> = emptyMap(),
    ): WorldSnapshot {
        val map = WorldMap(16, 12, Terrain.SAND)
        map.setTerrain(6, 2, Terrain.GRASS)
        val people = listOf(
            Colonist(1, "Alba", Cell(10, 6), Role.LUMBER, 0, Job.IDLE),
            Colonist(2, "Bruno", Cell(12, 4), Role.BUILD, 0, Job.IDLE),
        )
        val nests = buildings.associate { site ->
            site.layout().inside.first() to FoodPlot(FoodPlot.Kind.COOP, 0, 32, eggs.getValue(site.id))
        }
        val doors = buildings.associate { site ->
            site.id to if (site.id == 8L) DoorState.CLOSED else DoorState.HELD_OPEN
        }
        val colony = ColonySnapshot(
            emptyMap(), emptyMap(), emptyMap(), mapOf(stockpile to Stockpile.FOOD),
            buildings, people, nests, doors = doors, hens = hens, forageConsumed = consumed,
        )
        return WorldSnapshot("Gallinas", 0, 100, 42, 42, 1, map.snapshot(), emptyList(), colony)
    }

    private fun finishedCoop(id: Long, origin: Cell) =
        Building(id, BuildingType.COOP, origin, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
}
