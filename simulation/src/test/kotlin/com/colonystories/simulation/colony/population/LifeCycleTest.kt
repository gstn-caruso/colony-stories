package com.colonystories.simulation.colony.population

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.colony.social.Relationship
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class LifeCycleTest {
    private val seed = 136L
    private val tomorrow = WorldCalendar.date(80)
    private val stand = Cell(3, 3)
    private val rock = Cell(4, 3)

    @Test
    fun birthdaysUseTheGregorianAnniversaryIncludingFebruary29() {
        val resident = Population.Resident(LocalDate.of(2000, 2, 29))
        for (stage in LifeStage.entries.drop(1)) {
            val birthday = resident.bornOn.plusYears(stage.from.toLong())
            assertEquals(stage.from - 1, resident.ageOn(birthday.minusDays(1)))
            assertEquals(stage, LifeStage.at(resident.ageOn(birthday)))
        }
        assertEquals(1, resident.ageOn(LocalDate.of(2001, 2, 28)))
        assertEquals(3, resident.ageOn(LocalDate.of(2004, 2, 28)))
        assertEquals(4, resident.ageOn(LocalDate.of(2004, 2, 29)))
        val founders = WorldState.newExpandedColony("Generaciones", seed, 20).snapshot().colony!!.population
        assertEquals(20, founders.residents.size)
        assertTrue(founders.residents.values.all { it.ageOn(WorldCalendar.date(0)) in 24..34 })
        assertEquals((75..90).toSet(), (1L..300).map { LifeSpan.deathAge(seed, it) }.toSet())
    }

    @Test
    fun elderQuarriesThreeTicksOutOfFourAndReceivesTheSameYieldAndExperience() {
        val job = Job(Action.QUARRY, 0, rock, stand, 0)
        val person = Colonist(1, "Ada", stand, Role.GATHER, 0, job)
        fun quarry(age: Long): WorldState {
            val population = Population(residents = mapOf(1L to Population.Resident(tomorrow.minusYears(age))))
            val colony = ColonySnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), listOf(person),
                rocks = mapOf(rock to Rock(true, 0)), population = population)
            return restore(colony)
        }
        val elder = quarry(65)
        val adult = quarry(64)
        elder.advanceTicks(4)
        adult.advanceTicks(4)
        assertEquals(3, elder.colony().snapshot().rocks.getValue(rock).progress)
        assertEquals(4, adult.colony().snapshot().rocks.getValue(rock).progress)
        elder.advanceTicks(12)
        adult.advanceTicks(8)
        for (world in listOf(elder, adult)) {
            val state = world.colony().snapshot()
            assertEquals(Rock.YIELD, state.colonists.single().experienceIn(Role.GATHER))
            assertEquals(Rock.YIELD, state.unitsAt(rock, Resource.STONE))
        }
    }

    @Test
    fun widowedParentKeepsPregnancyAndRemarriesWithoutLosingAncestry() {
        val people = (1L..3L).map { Colonist(it, "Persona $it", stand, Role.FREE, 0, Job.IDLE) }
        val home = Building(10, BuildingType.FAMILY_HOME, Cell(6, 4), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val dates = people.associate { person ->
            val years = if (person.id == 1L) LifeSpan.deathAge(seed, 1) else 25
            person.id to Population.Resident(tomorrow.minusYears(years.toLong()))
        }
        val family = Population.Household(1, 2, home.id, tomorrow)
        val colony = ColonySnapshot(emptyMap(), emptyMap(), mapOf(stand to ItemStack(Resource.FOOD, 16)), emptyMap(),
            listOf(home), people, population = Population(residents = dates, households = mapOf(12L to family)),
            relationships = mapOf(Relationship.Direction(2, 3) to Relationship(2), Relationship.Direction(3, 2) to Relationship(2)))
        val world = restore(colony)
        world.advanceTicks(1)
        val before = world.colony().snapshot().population
        val child = before.residents.entries.single { it.value.householdId == 12L }.key
        assertEquals(listOf(LifeEvent.Kind.WIDOWED, LifeEvent.Kind.CHILD), before.histories.getValue(2).takeLast(2).map { it.kind })
        assertTrue(world.colony().formHousehold(2, 3))
        val population = world.colony().snapshot().population
        assertEquals(home.id, population.households.values.single { 3 in it.adults }.homeId)
        assertFalse(population.eligiblePartners(2, child))
        assertEquals(12L, population.residents.getValue(child).householdId)
        val snapshot = world.snapshot()
        WorldState.restore(snapshot)
    }

    @Test
    fun orphanReceivesAccessibleCareAndASoleInfantCanForage() {
        fun orphan(withCarer: Boolean): WorldState {
            val parents = (1L..2L).associateWith { Population.Resident(tomorrow.minusYears(LifeSpan.deathAge(seed, it).toLong())) }
            val infant = Colonist(6, "Bebé", stand, Role.FREE, null, 0, Job.IDLE,
                ColonySnapshot.HUNGER_CRITICAL, ColonySnapshot.MAX_HEALTH, Job.IDLE)
            val people = parents.keys.map { Colonist(it, "Progenitor", stand, Role.FREE, 0, Job.IDLE) } + infant
            val carer = Colonist(7, "Vecina", stand, Role.FREE, 0, Job.IDLE)
            val population = Population(residents = parents + (6L to Population.Resident(tomorrow.minusDays(2), householdId = 5)) +
                (if (withCarer) mapOf(7L to Population.Resident(tomorrow.minusYears(25))) else emptyMap()),
                households = mapOf(5L to Population.Household(1, 2)))
            val colony = ColonySnapshot(emptyMap(), mapOf(stand to Bush(false, 4)),
                if (withCarer) mapOf(Cell(3, 4) to ItemStack(Resource.FOOD, 2)) else emptyMap(), emptyMap(),
                emptyList(), if (withCarer) people + carer else people, population = population)
            return restore(colony)
        }
        val withCarer = orphan(true)
        withCarer.advanceTicks(1)
        val care = withCarer.colony().snapshot().colonists.single { it.id == 7L }.job
        assertEquals(JobReason.INFANT_CARE, care.reason)
        assertEquals(6L, care.buildingId)
        repeat(20) { if (withCarer.colony().snapshot().colonists.first { it.id == 6L }.hunger > 0) withCarer.advanceTicks(1) }
        assertEquals(0, withCarer.colony().snapshot().colonists.first { it.id == 6L }.hunger)

        val alone = orphan(false)
        alone.advanceTicks(15)
        assertTrue(alone.colony().snapshot().colonists.single().hunger < ColonySnapshot.HUNGER_CRITICAL)
    }

    private fun restore(colony: ColonySnapshot): WorldState {
        val map = MapSnapshot(16, 12, List(16 * 12) { Terrain.GRASS })
        return WorldState.restore(WorldSnapshot("Ciclo", 79, 30, seed, seed, 1, map, emptyList(), colony))
    }
}
