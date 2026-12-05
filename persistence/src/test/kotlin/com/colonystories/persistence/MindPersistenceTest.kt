package com.colonystories.persistence

import com.colonystories.economy.internal.*
import com.colonystories.simulation.*
import com.colonystories.simulation.ColonySnapshot.*
import com.colonystories.simulation.MindState.Dynamics
import com.colonystories.simulation.MindState.FoodMemory
import com.colonystories.simulation.WorldState.Companion.restore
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
    @Throws(Exception::class)
    fun schemaTwelveKeepsScarcityHistoryAndStartsWithAnEmptyMindRecord() {
        val world: WorldState = rationWorld()
        world.advanceTicks(14)
        val before = world.snapshot()
        assertEquals(RationDecision.Status.SHARED, first(world).scarcity.lastDecision!!.status)
        assertNotNull(first(world).mind.ration)
        val base = directory!!.resolve("version-12")
        val file = Path.of(base.toString() + ".mv.db")
        repository.save(file, before)
        DriverManager.getConnection("jdbc:h2:file:" + base, "sa", "").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("DROP TABLE mind_decisions, food_memories, colonist_minds")
                statement.executeUpdate("UPDATE world_metadata SET schema_version = 12")
            }
        }
        val loaded = repository.load(file)
        val loadedFirst: Colonist = loaded.colony!!.colonists.first()
        assertEquals(MindState.EMPTY, loadedFirst.mind)
        assertEquals(before.colony!!.colonists.first().scarcity, loadedFirst.scarcity)
        assertEquals(before.colony!!.piles, loaded.colony!!.piles)
        repository.save(file, loaded)
        assertEquals(loaded, repository.load(file))
    }

    @Test
    @Throws(Exception::class)
    fun schemaThirteenKeepsTheMindAndStartsWithNoIdentificationOrRepression() {
        val world: WorldState = rationWorld()
        world.advanceTicks(14)
        val before = world.snapshot()
        assertNotNull(first(world).mind.ration)
        assertEquals(Dynamics.EMPTY, first(world).mind.dynamics)
        val base = directory!!.resolve("version-13")
        val file = Path.of(base.toString() + ".mv.db")
        repository.save(file, before)
        DriverManager.getConnection("jdbc:h2:file:" + base, "sa", "").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    "ALTER TABLE colonist_minds DROP COLUMN repression_tick, substitution_cell, " +
                        "identification_figure, identification_tick"
                )
                statement.executeUpdate("UPDATE world_metadata SET schema_version = 13")
            }
        }
        val loaded = repository.load(file)
        assertEquals(before.colony!!.colonists, loaded.colony!!.colonists)
        assertTrue(loaded.colony!!.relationships.isEmpty())
        assertNull(loaded.colony!!.lastConversation)
        repository.save(file, before)
        assertEquals(before, repository.load(file))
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
