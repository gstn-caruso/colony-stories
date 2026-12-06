package com.colonystories.persistence.h2.colony.social

import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.social.ChronicleEntry
import com.colonystories.simulation.colony.social.Relationship
import com.colonystories.simulation.colony.social.Relationship.FoodGesture.Kind
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.saves.SaveException
import java.nio.file.Path
import java.sql.DriverManager
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class RelationshipPersistenceTest {
    @TempDir lateinit var directory: Path
    private val repository = H2SaveRepository()

    @Test
    fun theLastConversationAndGestureSurviveSavingInOrderEvenWhenTheyShareATick() {
        val file = directory.resolve("vinculos.mv.db")
        val world = afterSharedMeal()
        val before = world.snapshot()
        val colony = before.colony!!
        val firstConversation = colony.lastConversation!!
        assertEquals(Kind.RECEIVED_RATION, colony.relationship(2, 1).lastFoodGesture?.kind)
        assertEquals(2, colony.chronicle.size)
        val (meal, talk) = colony.chronicle
        assertEquals(ChronicleEntry.Food(12, 1, 2, Kind.RECEIVED_RATION, 2), meal)
        assertInstanceOf(ChronicleEntry.Talk::class.java, talk)
        assertEquals(meal.tick, talk.tick)
        assertEquals(firstConversation.tick, talk.tick)

        repository.save(file, before)
        val loaded = repository.load(file)
        assertEquals(before, loaded)
        val resumed = WorldState.restore(loaded)
        world.advanceTicks(120)
        resumed.advanceTicks(120)
        val continued = world.snapshot()
        assertEquals(firstConversation.tick + 120, continued.colony!!.lastConversation!!.tick)
        assertEquals(2L, continued.colony!!.lastConversation!!.initiatorId)
        assertEquals(3, continued.colony!!.chronicle.size)
        assertEquals(colony.chronicle, continued.colony!!.chronicle.dropLast(1))
        assertEquals(continued, resumed.snapshot())

        repository.save(file, continued)
        assertEquals(continued, repository.load(file))
    }

    @Test
    fun loadingRejectsFoodGesturesConversationsAndChronicleEntriesFromFutureTicks() {
        val file = directory.resolve("futuro.mv.db")
        val before = afterSharedMeal().snapshot()
        repository.save(file, before)
        editSave(file, "UPDATE colonist_relationships SET gesture_tick = 999 WHERE gesture_tick IS NOT NULL")
        assertThrows(SaveException::class.java) { repository.load(file) }

        repository.save(file, before)
        editSave(file, "UPDATE last_conversation SET tick = 999")
        assertThrows(SaveException::class.java) { repository.load(file) }

        repository.save(file, before)
        editSave(file, "UPDATE colony_chronicle SET tick = 999 WHERE tick = (SELECT MAX(tick) FROM colony_chronicle)")
        assertThrows(SaveException::class.java) { repository.load(file) }
    }

    private fun editSave(file: Path, command: String) {
        val base = file.toString().removeSuffix(".mv.db")
        DriverManager.getConnection("jdbc:h2:file:$base", "sa", "").use { connection ->
            connection.createStatement().use { it.execute(command) }
        }
    }

    private fun afterSharedMeal(): WorldState {
        val seed = 42L
        val hungry = ColonySnapshot.HUNGER_CRITICAL - 1
        val memory = ScarcityMemory(listOf(1L), emptyMap(), null, 1)
        val people = listOf(
            Colonist(1, "Alba", Cell(2, 3), Role.FREE, null, 0, Job.IDLE,
                hungry, ColonySnapshot.MAX_HEALTH, Job.IDLE, scarcity = memory),
            Colonist(2, "Bruno", Cell(4, 3), Role.FREE, null, 0, Job.IDLE,
                hungry, ColonySnapshot.MAX_HEALTH, Job.IDLE),
        )
        val ration = mapOf(Cell(3, 3) to ItemStack(Resource.FOOD, 1))
        val colony = ColonySnapshot(emptyMap(), emptyMap(), ration, emptyMap(), emptyList(), people)
        val map = MapSnapshot(8, 8, List(64) { Terrain.GRASS })
        val world = WorldState.restore(WorldSnapshot("Vínculos", 10, 3, seed, seed, 1, map, emptyList(), colony))
        world.advanceTicks(2)
        return world
    }
}
