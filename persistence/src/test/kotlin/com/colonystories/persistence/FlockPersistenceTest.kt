package com.colonystories.persistence

import com.colonystories.economy.internal.FoodPlot
import com.colonystories.economy.internal.Resource
import com.colonystories.economy.internal.Stockpile
import com.colonystories.simulation.BuildingType
import com.colonystories.simulation.Cell
import com.colonystories.simulation.ColonySnapshot
import com.colonystories.simulation.ColonySnapshot.Building
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.ColonySnapshot.DoorState
import com.colonystories.simulation.ColonySnapshot.Job
import com.colonystories.simulation.ColonySnapshot.Role
import com.colonystories.simulation.HenSnapshot
import com.colonystories.simulation.Terrain
import com.colonystories.simulation.WorldMap
import com.colonystories.simulation.WorldSnapshot
import com.colonystories.simulation.WorldState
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
        assertEquals(1, journey.first().navigation!!.stepTicks)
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

    @Test
    fun schemaSixteenRestoresIndividualLayingInCoopIdOrderAndPreservesHarvestAndDoors() {
        val earlierId = finishedCoop(4, Cell(1, 6))
        val laterId = finishedCoop(8, coop.origin)
        val earlierNest = earlierId.layout().inside.first()
        val laterNest = laterId.layout().inside.first()
        val buildings = listOf(laterId, earlierId)
        val hens = buildings.flatMapIndexed { index, site ->
            site.layout().inside.mapIndexed { bed, cell ->
                HenSnapshot(10L + 2 * index + bed, cell, site.id)
            }
        }
        val file = directory.resolve("esquema-16.mv.db")
        repository.save(file, fixture(buildings, hens, mapOf(earlierId.id to 4, laterId.id to 2)))
        val path = file.toString().removeSuffix(".mv.db")
        DriverManager.getConnection("jdbc:h2:file:$path", "sa", "").use { db ->
            db.createStatement().use { sql ->
                sql.execute("DROP TABLE hen_navigation_cells, hen_navigation, hens, forage_consumption")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 16")
                sql.executeUpdate("UPDATE food_plots SET growth = 3 WHERE harvest_units = 4")
                sql.executeUpdate("UPDATE food_plots SET growth = 1 WHERE harvest_units = 2")
            }
        }

        val migrated = repository.load(file)
        val colony = checkNotNull(migrated.colony)
        assertEquals(104L, migrated.nextEntityId)
        assertEquals(listOf(100L, 101L, 102L, 103L), colony.hens.map { it.id })
        assertEquals(listOf(4L, 4L, 8L, 8L), colony.hens.map { it.homeId })
        assertEquals(listOf(3, 3, 1, 1), colony.hens.map { it.layingProgress })
        assertEquals(4, colony.foodPlots.getValue(earlierNest).units)
        assertEquals(2, colony.foodPlots.getValue(laterNest).units)
        assertEquals(DoorState.HELD_OPEN, colony.doors[earlierId.id])
        assertEquals(DoorState.CLOSED, colony.doors[laterId.id])

        val world = WorldState.restore(migrated)
        world.colony().assign(1, Role.FARM)
        world.colony().assign(2, Role.HAUL)
        world.advanceTicks(110)
        assertEquals(0, world.colony().snapshot().foodPlots.getValue(earlierNest).units)
        assertEquals(0, world.colony().snapshot().foodPlots.getValue(laterNest).units)
        assertTrue(world.colony().snapshot().unitsAt(stockpile, Resource.FOOD) > 0)
        repository.save(file, world.snapshot())
        assertEquals(world.snapshot(), repository.load(file))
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
