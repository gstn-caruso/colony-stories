package com.colonystories.persistence

import com.colonystories.economy.internal.ItemStack
import com.colonystories.economy.internal.Resource
import com.colonystories.simulation.Cell
import com.colonystories.simulation.ChronicleEntry
import com.colonystories.simulation.ColonySnapshot
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.ColonySnapshot.Job
import com.colonystories.simulation.ColonySnapshot.Role
import com.colonystories.simulation.MapSnapshot
import com.colonystories.simulation.Relationship
import com.colonystories.simulation.Relationship.FoodGesture.Kind
import com.colonystories.simulation.ScarcityMemory
import com.colonystories.simulation.Terrain
import com.colonystories.simulation.WorldSnapshot
import com.colonystories.simulation.WorldState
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
    fun schemaFifteenKeepsRelationshipsAndTheLastConversationWithAnEmptyChronicle() {
        val file = directory.resolve("version-15.mv.db")
        val before = afterSharedMeal().snapshot()
        repository.save(file, before)
        editSave(file, "DROP TABLE colony_chronicle")
        editSave(file, "UPDATE world_metadata SET schema_version = 15")

        val loaded = repository.load(file)
        val colony = loaded.colony!!
        assertEquals(before.colony!!.relationships, colony.relationships)
        assertEquals(before.colony!!.lastConversation, colony.lastConversation)
        assertTrue(colony.chronicle.isEmpty())

        val resumed = WorldState.restore(loaded)
        resumed.advanceTicks(120)
        val continued = resumed.snapshot()
        assertEquals(before.tick + 120, continued.colony!!.chronicle.single().tick)
        repository.save(file, continued)
        assertEquals(continued, repository.load(file))
    }

    @Test
    fun schemaFourteenKeepsIdealsAndScarcityMemoriesAndStartsWithNeutralTrust() {
        val file = directory.resolve("version-14.mv.db")
        val before = afterSharedMeal().snapshot()
        repository.save(file, before)
        editSave(file, "DROP TABLE last_conversation, colonist_relationships")
        editSave(file, "UPDATE world_metadata SET schema_version = 14")

        val loaded = repository.load(file)
        val colony = loaded.colony!!
        assertEquals(before.colony!!.colonists, colony.colonists)
        assertEquals(listOf(1L), colony.colonists[0].scarcity.maximumHungerTicks)
        assertEquals(mapOf(1L to 1), colony.colonists[1].scarcity.sharesReceived)
        assertEquals(Relationship.NEUTRAL, colony.relationship(1, 2))
        assertEquals(Relationship.NEUTRAL, colony.relationship(2, 1))
        assertNull(colony.lastConversation)
        assertTrue(colony.chronicle.isEmpty())

        repository.save(file, loaded)
        assertEquals(loaded, repository.load(file))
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
        editSave(file, "UPDATE colony_chronicle SET tick = 999 WHERE entry_order = 1")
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
