package com.colonystories.application.acceptance

import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.population.Deceased
import com.colonystories.simulation.colony.population.Grave
import com.colonystories.simulation.colony.population.LifeEvent
import com.colonystories.simulation.colony.population.LifeSpan
import com.colonystories.simulation.colony.population.Population
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class LifeCycleAcceptanceTest {
    @TempDir lateinit var directory: Path

    private val seed = 42L
    private val repository = H2SaveRepository()
    private val midnight = 7L * WorldCalendar.TICKS_PER_DAY - WorldCalendar.TICKS_PER_DAY / 3
    private val cemetery = 30L

    private fun world(deaths: Int, workers: Int, sites: List<Building>, stone: Int = 0): WorldState {
        val people = (1..deaths + workers).map { number ->
            val position = Cell(2 + number % 4, 5 + number % 2)
            Colonist(number.toLong(), "Habitante $number", position, Role.FREE, 0, Job.IDLE)
        }
        val tomorrow = WorldCalendar.date(midnight)
        val dates = people.associate { person ->
            val age = if (person.id <= deaths) LifeSpan.deathAge(seed, person.id) else 28
            person.id to Population.Resident(tomorrow.minusYears(age.toLong()))
        }
        val piles = buildMap {
            put(Cell(3, 4), ItemStack(Resource.FOOD, 16))
            if (stone > 0) put(Cell(8, 5), ItemStack(Resource.STONE, stone))
        }
        val colony = ColonySnapshot(emptyMap(), emptyMap(), piles, emptyMap(), sites, people, population = Population(residents = dates))
        val map = MapSnapshot(24, 16, List(24 * 16) { Terrain.GRASS })
        return WorldState.restore(WorldSnapshot("Colonia del recuerdo", midnight - 1, 50, seed, seed, 1, map, emptyList(), colony))
    }

    private fun finished(id: Long, type: BuildingType, position: Cell, rotation: Int = 0) =
        Building(id, type, position, rotation, true, 0, 0, ColonySnapshot.FULL_CONDITION)

    private fun reload(world: WorldState): WorldState {
        val file = directory.resolve("recuerdo.mv.db")
        val snapshot = world.snapshot()
        repository.save(file, snapshot)
        val saved = repository.load(file)
        assertEquals(snapshot, saved)
        return WorldState.restore(saved)
    }

    private fun until(world: WorldState, condition: (Population) -> Boolean) {
        repeat(600) {
            if (condition(world.colony().snapshot().population)) return
            world.advanceTicks(1)
        }
        fail<Unit>("La colonia no alcanzó el estado esperado: ${world.colony().snapshot().population}")
    }

    @Test
    fun sixGravesAreExclusiveAcrossConcurrentTransfersAndReloads() {
        val site = finished(cemetery, BuildingType.CEMETERY, Cell(12, 6), 1)
        val world = world(7, 3, listOf(site))
        val beforeDeath = reload(world)
        world.advanceTicks(1)
        beforeDeath.advanceTicks(1)
        assertEquals(world.snapshot(), beforeDeath.snapshot())
        val deaths = world.colony().snapshot().population.deceased
        assertEquals(7, deaths.size)
        assertEquals(listOf(1L, 2L, 3L), deaths.filterValues { it.carrier != null }.keys.sorted())
        until(world) { it.deceased.values.any { dead -> dead.carrying } }
        val moving = reload(world)
        until(world) { it.deceased.values.count { dead -> dead.buriedOn != null } == 6 }
        moving.advanceTicks(world.snapshot().tick - moving.snapshot().tick)
        assertEquals(world.snapshot(), moving.snapshot())
        val final = reload(world)
        val population = final.colony().snapshot().population
        assertEquals(6, population.deceased.values.mapNotNull { it.grave }.distinct().size)
        assertNull(population.deceased.getValue(7).grave)
        assertEquals(site.layout().blocked.toSet(), population.deceased.values.filter { it.buriedOn != null }.map { it.location }.toSet())
        assertFalse(final.colony().designateDismantling(cemetery))
        assertEquals(1, population.histories.getValue(1).count { it.kind == LifeEvent.Kind.DEATH })
        assertEquals(1, population.histories.getValue(1).count { it.kind == LifeEvent.Kind.BURIAL })
    }

    @Test
    fun interruptedCarrierDropsRemainsAndAnotherResidentCompletesTheBurial() {
        val first = finished(cemetery, BuildingType.CEMETERY, Cell(12, 6))
        val second = finished(31, BuildingType.CEMETERY, Cell(17, 6), 3)
        val world = world(1, 2, listOf(first, second))
        until(world) { it.deceased[1]?.carrying == true && it.deceased.getValue(1).location.x >= 7 }
        val previous = world.colony().snapshot().population.deceased.getValue(1)
        assertTrue(world.colony().designateDismantling(cemetery))
        val dropped = world.colony().snapshot().population.deceased.getValue(1)
        assertEquals(previous.location, dropped.location)
        assertNull(dropped.carrier)
        assertNull(dropped.grave)
        assertTrue(world.colony().enlist(checkNotNull(previous.carrier)))
        val resumed = reload(world)
        until(resumed) { it.deceased.getValue(1).carrying }
        val transfer = resumed.colony().snapshot().population.deceased.getValue(1)
        assertNotEquals(previous.carrier, transfer.carrier)
        assertEquals(second.id, transfer.grave?.cemetery)
        until(resumed) { it.deceased.getValue(1).buriedOn != null }
        reload(resumed)
    }

    @Test
    fun aVacantColonyCanWelcomeImmigrantsAndBuryItsFounder() {
        val cabin = finished(31, BuildingType.CABIN, Cell(8, 8))
        val world = world(1, 0, listOf(cabin, finished(cemetery, BuildingType.CEMETERY, Cell(12, 6))))
        world.advanceTicks(1)
        val empty = reload(world)
        assertTrue(empty.colony().snapshot().colonists.isEmpty())
        assertEquals(Population.Immigration.READY, empty.colony().immigration())
        assertTrue(empty.colony().acceptImmigrants())
        assertEquals(2, empty.colony().snapshot().colonists.size)
        until(empty) { it.deceased.getValue(1).buriedOn != null }
        reload(empty)
    }

    @Test
    fun deathOfACarrierReleasesTheGraveAndPreservesBothIdentities() {
        val site = finished(cemetery, BuildingType.CEMETERY, Cell(12, 6))
        val previous = world(1, 1, listOf(site)).snapshot()
        val base = checkNotNull(previous.colony)
        val person = base.colonists.first()
        val grave = Grave(cemetery, 0)
        val transfer = Job(ColonySnapshot.Action.MOVE, 0, null, site.layout().graveAccess(grave.slot), 0,
            reason = ColonySnapshot.JobReason.BURIAL)
        val deadId = 25L
        val date = WorldCalendar.date(previous.tick)
        val dead = Deceased("Elena", ColonySnapshot.Gender.FEMININE, Population.Resident(date.minusYears(80)),
            mapOf(Role.BUILD to 17), false, previous.tick - 1, person.position, grave, person.id, carrying = true)
        val population = base.population.copy(deceased = mapOf(deadId to dead),
            histories = base.population.histories + (deadId to listOf(LifeEvent(date, LifeEvent.Kind.DEATH))))
        val initial = ColonySnapshot(base.trees, base.bushes, base.piles, base.stockpiles, base.buildings,
            listOf(person.assign(transfer), base.colonists.last()), population = population)
        val world = WorldState.restore(WorldSnapshot(previous.name, previous.tick, previous.nextEntityId, seed, seed, 1,
            previous.map, emptyList(), initial))
        val resumed = reload(world)
        resumed.advanceTicks(1)
        val after = resumed.colony().snapshot().population.deceased
        assertEquals(person.position, after.getValue(deadId).location)
        assertEquals(person.position, after.getValue(person.id).location)
        assertEquals(2L, after.getValue(deadId).carrier)
        assertNull(after.getValue(person.id).carrier)
        until(resumed) { it.deceased.values.all { record -> record.buriedOn != null } }
        assertEquals(17, reload(resumed).colony().snapshot().population.deceased.getValue(deadId).experience[Role.BUILD])
    }

    @Test
    fun buildersDeliverStoneAndCompleteARotatedCemetery() {
        val world = world(0, 2, emptyList(), stone = 12)
        val id = world.colony().place(BuildingType.CEMETERY, Cell(10, 6), 3)
        repeat(400) {
            if (world.colony().buildingAt(Cell(10, 6))?.complete == false) world.advanceTicks(1)
        }
        val site = world.colony().snapshot().buildings.single()
        assertTrue(site.complete)
        assertEquals(12, site.definition.units)
        assertEquals(48, site.definition.work)
        assertEquals(3, site.width())
        assertEquals(4, site.height())
        assertEquals(6, site.layout().blocked.size)
        assertTrue(site.layout().inside.all(world.colony()::walkable))
        assertTrue(site.layout().blocked.none(world.colony()::walkable))
        assertTrue(world.colony().designateDismantling(id))
        reload(world)
    }
}
