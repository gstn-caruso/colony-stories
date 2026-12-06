package com.colonystories.persistence.h2.colony.people

import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colonists.mind.MindState.Dynamics
import com.colonystories.simulation.colonists.mind.MindState.FoodMemory
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.restore
import com.colonystories.usecases.saves.SaveRepository
import java.nio.file.Path
import java.sql.DriverManager
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class MindPersistenceTest {
    @TempDir var directory: Path? = null
    private val repository: SaveRepository = H2SaveRepository()

    @Test
    fun resumeWhileTheRecipientAndTheEmergencyHarvesterAreBothTraveling() {
        val world: WorldState = rationWorld()
        world.advanceTicks(1)

        assertEquals(RationDecision.Status.PENDING, first(world).scarcity.lastDecision!!.status)
        assertEquals(JobReason.EMERGENCY_HARVEST, first(world).job.reason)
        assertFalse(first(world).mind.food.isEmpty())
        assertSameContinuation(world, "recoleccion", 15)
    }

    @Test
    fun resumeWithPostponedWorkAndAgainWhileRestingWithGuilt() {
        val destination = Cell(0, 2)
        val cabin =
            Building(
                3,
                BuildingType.CABIN,
                Cell(6, 4),
                0,
                true,
                0,
                0,
                ColonySnapshot.FULL_CONDITION,
            )
        val job =
            Job(
                ColonySnapshot.Action.DELIVER,
                0,
                null,
                destination,
                2,
                Resource.WOOD,
                JobReason.OWN_PROFESSION,
            )
        val first =
            Colonist(
                1,
                "Alba",
                Cell(14, 2),
                ColonySnapshot.Role.HAUL,
                Resource.WOOD,
                2,
                job,
                0,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
                emptyMap(),
                0,
                ColonySnapshot.FATIGUE_REST_THRESHOLD - 1,
            )
        val second = Colonist(2, "Bruno", Cell(14, 10), ColonySnapshot.Role.FREE, 0, Job.IDLE)
        val colony =
            ColonySnapshot(
                emptyMap(),
                emptyMap(),
                emptyMap(),
                mapOf(destination to Stockpile.WOOD),
                listOf(cabin),
                listOf(first, second),
            )
        val world: WorldState = restore(colony)
        world.advanceTicks(1)
        assertEquals(job, first(world).mind.duty.postponed)
        assertSameContinuation(restore(world.snapshot()), "compromiso", 45)
        var tick = 0
        while (tick < 25 && !first(world).mind.duty.resting) {
            world.advanceTicks(1)
            tick++
        }

        assertTrue(first(world).mind.duty.resting)
        assertTrue(first(world).mind.duty.guiltTick > 0)
        assertSameContinuation(world, "descanso", 45)
    }

    @Test
    fun anActiveSubstitutionAndAnIdentificationSurviveSavingAndLoading() {
        val bush = Cell(7, 2)
        val dynamics = Dynamics(1, null, 2, 2)
        val mind =
            MindState(
                mutableListOf<FoodMemory>(),
                MindState.EMPTY.duty,
                0,
                0,
                null,
                null,
                null,
                dynamics,
            )
        val scarcity = ScarcityMemory(mutableListOf<Long>(), mapOf(2L to 2), null, 1)
        val first =
            Colonist(
                1,
                "Alba",
                Cell(1, 2),
                ColonySnapshot.Role.FREE,
                null,
                0,
                Job.IDLE,
                0,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
                emptyMap(),
                0,
                0,
                scarcity,
                mind,
            )
        val second = Colonist(2, "Bruno", Cell(13, 10), ColonySnapshot.Role.FREE, 0, Job.IDLE)
        val colony =
            ColonySnapshot(
                emptyMap(),
                mapOf(bush to Bush(true, 4)),
                emptyMap(),
                emptyMap(),
                mutableListOf<Building>(),
                listOf(first, second),
            )
        val world: WorldState = restore(3, colony)
        world.advanceTicks(1)
        assertEquals(bush, first(world).mind.dynamics.substitutionTarget)
        assertSameContinuation(world, "retorno", 10)
        assertEquals(0, first(world).mind.dynamics.repressionTick)
        assertEquals(2, first(world).mind.dynamics.identificationFigure)
    }

    private fun assertSameContinuation(world: WorldState, name: String, ticks: Int) {
        val path = directory!!.resolve(name + ".mv.db")
        val before = world.snapshot()
        repository.save(path, before)
        val loaded = repository.load(path)
        assertEquals(before, loaded)
        val resumed = restore(loaded)
        world.advanceTicks(ticks.toLong())
        resumed.advanceTicks(ticks.toLong())
        assertEquals(world.snapshot(), resumed.snapshot())
    }

    companion object {
        private const val SEED: Long = 5

        private fun rationWorld(): WorldState {
            val scarcity = ScarcityMemory(mutableListOf<Long>(), emptyMap(), null, -1)
            val first =
                Colonist(
                    1,
                    "Alba",
                    Cell(1, 2),
                    ColonySnapshot.Role.FREE,
                    null,
                    0,
                    Job.IDLE,
                    359,
                    ColonySnapshot.MAX_HEALTH,
                    Job.IDLE,
                    emptyMap(),
                    0,
                    0,
                    scarcity,
                )
            val second =
                Colonist(
                    2,
                    "Bruno",
                    Cell(4, 2),
                    ColonySnapshot.Role.FREE,
                    null,
                    0,
                    Job.IDLE,
                    359,
                    ColonySnapshot.MAX_HEALTH,
                    Job.IDLE,
                )
            val bushes: Map<Cell, Bush> = mapOf(Cell(7, 2) to Bush(false, 4))
            val piles: Map<Cell, ItemStack> =
                mapOf(Cell(2, 2) to ItemStack(Resource.FOOD, 1))
            return restore(
                ColonySnapshot(
                    emptyMap(),
                    bushes,
                    piles,
                    emptyMap(),
                    mutableListOf<Building>(),
                    listOf(first, second),
                )
            )
        }

        private fun restore(colony: ColonySnapshot): WorldState {
            return restore(0, colony)
        }

        private fun restore(tick: Long, colony: ColonySnapshot): WorldState {
            val terrain = MapSnapshot(16, 12, List(16 * 12) { Terrain.GRASS })
            return restore(
                WorldSnapshot(
                    "Mente",
                    tick,
                    4,
                    SEED,
                    SEED,
                    1,
                    terrain,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        }

        private fun first(world: WorldState): Colonist {
            return world.snapshot().colony!!.colonists.first()
        }
    }
}
