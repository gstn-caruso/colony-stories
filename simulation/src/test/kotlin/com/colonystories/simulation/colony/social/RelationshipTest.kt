package com.colonystories.simulation.colony.social

import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.DoorState
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.social.Conversation.Topic
import com.colonystories.simulation.colony.social.Relationship.Direction
import com.colonystories.simulation.colony.social.Relationship.FoodGesture
import com.colonystories.simulation.colony.social.Relationship.FoodGesture.Kind
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCommand
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class RelationshipTest {
    @Test
    fun foundersCanTalkImmediatelyAndTiedSpeakersAlternateAtTheCooldown() {
        val colony = WorldState.newColony("Vínculos", SEED)
        colony.advanceTicks(1)
        val first = view(colony).lastConversation!!
        assertEquals(1L, first.tick)
        assertEquals(1L, first.initiatorId)
        assertEquals(2L, first.listenerId)
        assertEquals(Topic.SHARING, first.topic)

        // Both starting sharing ideals are within one point, so trust is still tied.
        colony.advanceTicks(119)
        assertEquals(first, view(colony).lastConversation)
        colony.advanceTicks(1)
        val second = view(colony).lastConversation!!
        assertEquals(121L, second.tick)
        assertEquals(Topic.DUTY, second.topic)
        assertEquals(2L, second.initiatorId)
        assertEquals(person(view(colony), 2).duty(SEED) >= 2, second.initiatorFavorsIdeal)
        assertEquals(person(view(colony), 1).duty(SEED) >= 2, second.listenerFavorsIdeal)

        colony.advanceTicks(120)
        val third = view(colony).lastConversation!!
        assertEquals(Topic.SHARING, third.topic)
        assertEquals(1L, third.initiatorId)
    }

    @Test
    fun agreementRaisesBothDirectionsAndKeepsTrustWithinBounds() {
        val colony = world(
            alba = colonist(1, sharing = 2),
            bruno = colonist(2, sharing = 4),
            relationships = mapOf(ALBA_TO_BRUNO to Relationship(4)),
        )
        colony.advanceTicks(1)
        val state = view(colony)
        assertTrue(state.lastConversation!!.initiatorFavorsIdeal)
        assertTrue(state.lastConversation.listenerFavorsIdeal)
        assertEquals(4, state.relationship(1, 2).trust)
        assertEquals(1, state.relationship(2, 1).trust)
        assertEquals(
            listOf(ChronicleEntry.Talk(1, 1, 2, Topic.SHARING, true, 0, 1)),
            state.chronicle,
        )
    }

    @Test
    fun strongDisagreementLowersOnlyTheStrongerIdealAndTheMoreTrustingColonistStartsNext() {
        val colony = world(alba = colonist(1, sharing = 3), bruno = colonist(2, sharing = 1))
        colony.advanceTicks(1)
        val state = view(colony)
        assertTrue(state.lastConversation!!.initiatorFavorsIdeal)
        assertFalse(state.lastConversation.listenerFavorsIdeal)
        assertEquals(-1, state.relationship(1, 2).trust)
        assertEquals(0, state.relationship(2, 1).trust)
        assertEquals(ChronicleEntry.Talk(1, 1, 2, Topic.SHARING, false, -1, 0), state.chronicle.single())

        colony.advanceTicks(120)
        assertEquals(2L, view(colony).lastConversation!!.initiatorId)
        assertEquals(1L, view(colony).lastConversation!!.lastTieStarterId)

        val mild = world(alba = colonist(1, sharing = 2), bruno = colonist(2, sharing = 1))
        mild.advanceTicks(1)
        assertTrue(view(mild).relationships.isEmpty())
        assertEquals(ChronicleEntry.Talk(1, 1, 2, Topic.SHARING, false, 0, 0), view(mild).chronicle.single())
    }

    @Test
    fun colonistsPreferChattingWithSomeoneTheyTrustAndAvoidMutualDistrust() {
        val carla = Colonist(3, "Carla", ALBA_START.plus(0, 1), Role.FREE, 0, Job.IDLE)
        val friendly = world(
            others = listOf(carla),
            relationships = mapOf(Direction(1, 3) to Relationship(2)),
        )
        val tense = world(
            relationships = mapOf(ALBA_TO_BRUNO to Relationship(-2), BRUNO_TO_ALBA to Relationship(-2)),
        )

        friendly.advanceTicks(1)
        tense.advanceTicks(1)

        assertEquals(3L, checkNotNull(view(friendly).lastConversation).listenerId)
        assertNull(view(tense).lastConversation)
    }

    @Test
    fun aClosedDoorBlocksConversationUntilOpenedAndAWallBlocksTheSamePath() {
        val door = world(buildings = listOf(building(BuildingType.DOOR, BETWEEN)), door = DoorState.CLOSED)
        door.advanceTicks(1)
        assertNull(view(door).lastConversation)

        assertTrue(door.colony().setDoorOpen(3, true))
        door.advanceTicks(1)
        assertEquals(2L, view(door).lastConversation!!.tick)

        val wall = world(buildings = listOf(building(BuildingType.WALL, BETWEEN)))
        wall.advanceTicks(1)
        assertNull(view(wall).lastConversation)
    }

    @Test
    fun colonistsCanBuildTrustWhileWorkingNextToEachOther() {
        val colony = world(
            alba = colonist(1, sharing = 2, role = Role.LUMBER),
            bruno = colonist(2, sharing = 2, role = Role.LUMBER),
            trees = mapOf(
                ALBA_START.plus(0, 1) to Tree(true, 0),
                BRUNO_START.plus(0, 1) to Tree(true, 0),
            ),
        )
        colony.advanceTicks(1)

        val state = view(colony)
        assertTrue(state.colonists.all { it.job.action == Action.CHOP })
        assertEquals(1, state.relationship(1, 2).trust)
        assertEquals(1, state.relationship(2, 1).trust)
    }

    @Test
    fun workEatingAndRestingTakePrecedence() {
        fun assertBusy(colony: WorldState, action: Action) {
            colony.advanceTicks(1)
            assertEquals(action, person(view(colony), 1).job.action)
            assertNull(view(colony).lastConversation)
        }

        val working = world(
            alba = colonist(1, role = Role.LUMBER),
            trees = mapOf(ALBA_START.plus(0, 1) to Tree(true, 0)),
        )
        val eating = world(
            alba = colonist(1, hunger = RationDecision.KEEP_HUNGER),
            piles = rationAt(BETWEEN),
        )
        val resting = world(
            alba = colonist(1, fatigue = ColonySnapshot.FATIGUE_REST_THRESHOLD),
            buildings = listOf(building(BuildingType.CABIN, ALBA_START.plus(-1, 2))),
        )
        assertBusy(working, Action.CHOP)
        assertBusy(eating, Action.EAT)
        assertBusy(resting, Action.REST)
    }

    @Test
    fun aShareAffectsOnlyTheRecipientAndOnlyAfterEating() {
        val colony = rationWorld(sharing = 2)
        colony.advanceTicks(1)
        assertEquals(RationDecision.Status.PENDING, person(view(colony), 1).scarcity.lastDecision!!.status)
        assertTrue(view(colony).relationships.isEmpty())
        assertTrue(view(colony).chronicle.isEmpty())

        colony.advanceTicks(1)
        val state = view(colony)
        assertEquals(RationDecision.Status.SHARED, person(state, 1).scarcity.lastDecision!!.status)
        assertEquals(Relationship(2, FoodGesture(3, Kind.RECEIVED_RATION)), state.relationship(2, 1))
        assertEquals(Relationship.NEUTRAL, state.relationship(1, 2))
        assertEquals(ChronicleEntry.Food(3, 1, 2, Kind.RECEIVED_RATION, 2), state.chronicle.single())
    }

    @Test
    fun aConsumedShareRecordsOnlyTheTrustThatFitsAtTheLimit() {
        val colony = rationWorld(sharing = 2, relationships = mapOf(BRUNO_TO_ALBA to Relationship(3)))
        colony.advanceTicks(2)

        assertEquals(4, view(colony).relationship(2, 1).trust)
        assertEquals(ChronicleEntry.Food(3, 1, 2, Kind.RECEIVED_RATION, 1), view(colony).chronicle.single())
    }

    @Test
    fun aCancelledShareLeavesExistingTrustAndTheFoodGestureIntact() {
        val old = Relationship(3, FoodGesture(1, Kind.RECEIVED_RATION))
        val colony = rationWorld(sharing = 2, relationships = mapOf(BRUNO_TO_ALBA to old))
        colony.advanceTicks(1)
        colony.schedule(3, WorldCommand.SetTerrain(BETWEEN.x, BETWEEN.y, Terrain.WATER))
        colony.advanceTicks(1)
        val state = view(colony)
        assertEquals(RationDecision.Status.CANCELLED, person(state, 1).scarcity.lastDecision!!.status)
        assertEquals(mapOf(BRUNO_TO_ALBA to old), state.relationships)
        assertEquals(1, state.unitsAt(BETWEEN, Resource.FOOD))
        assertTrue(state.chronicle.isEmpty())
    }

    @Test
    fun grievanceRequiresTheHungerGapAtDecisionAndAWalkablePathAtConsumption() {
        val witnessed = rationWorld(sharing = 0, hungerGap = 60, ration = ALBA_START)
        val smallerGap = rationWorld(sharing = 0, hungerGap = 59, ration = ALBA_START)
        val closedDoor = rationWorld(
            sharing = 0,
            hungerGap = 60,
            ration = ALBA_START,
            buildings = listOf(building(BuildingType.DOOR, BETWEEN)),
            door = DoorState.CLOSED,
        )
        for (colony in listOf(witnessed, smallerGap, closedDoor)) {
            colony.advanceTicks(1)
            assertEquals(0, person(view(colony), 1).hunger)
            assertEquals(RationDecision.Status.KEPT, person(view(colony), 1).scarcity.lastDecision!!.status)
        }
        val state = view(witnessed)
        assertEquals(Relationship(-2, FoodGesture(2, Kind.WITNESSED_RATION_KEPT)), state.relationship(2, 1))
        assertEquals(Relationship.NEUTRAL, state.relationship(1, 2))
        assertEquals(ChronicleEntry.Food(2, 1, 2, Kind.WITNESSED_RATION_KEPT, -2), state.chronicle.single())
        assertTrue(view(smallerGap).relationships.isEmpty())
        assertTrue(view(closedDoor).relationships.isEmpty())
        assertTrue(view(smallerGap).chronicle.isEmpty())
        assertTrue(view(closedDoor).chronicle.isEmpty())
    }

    @Test
    fun theChronicleKeepsTheLatestEntriesAndDoesNotChangePastSnapshots() {
        val history = (1L..32L).map { tick -> ChronicleEntry.Talk(tick, 1, 2, Topic.SHARING, true, 0, 0) }
        val colony = world(
            lastConversation = Conversation(32, Topic.SHARING, 1, 2, true, true, 1),
            chronicle = history,
        )
        val before = view(colony).chronicle
        colony.advanceTicks(120)

        val after = view(colony).chronicle
        assertEquals(32, after.size)
        assertEquals(history.drop(1), after.dropLast(1))
        assertEquals(152L, after.last().tick)
        assertEquals(history, before)
        assertThrows(UnsupportedOperationException::class.java) { (after as MutableList).clear() }
    }

    @Test
    fun trustAloneCanChangeWhoEatsAndPositiveTrustDoesNotStackWithReciprocity() {
        fun whoEats(sharing: Int, trust: Int, memory: ScarcityMemory = ScarcityMemory.EMPTY): Pair<Long, String> {
            val colony = rationWorld(
                sharing = sharing,
                relationships = mapOf(ALBA_TO_BRUNO to Relationship(trust)),
                scarcity = memory,
            )
            colony.advanceTicks(2)
            val state = view(colony)
            val eater = state.colonists.single { it.hunger == 0 }
            return eater.id to person(state, 1).mind.ration!!.calculation
        }
        assertEquals(1L, whoEats(sharing = 1, trust = 0).first)
        val trusted = whoEats(sharing = 1, trust = 2)
        assertEquals(2L, trusted.first)
        assertTrue(trusted.second.contains("+ confianza 1"))

        assertEquals(2L, whoEats(sharing = 2, trust = 0).first)
        val distrusted = whoEats(sharing = 2, trust = -2)
        assertEquals(1L, distrusted.first)
        assertTrue(distrusted.second.contains("− desconfianza 1"))

        val reciprocating = whoEats(sharing = 0, trust = 2, memory = ScarcityMemory(emptyList(), mapOf(2L to 1), null))
        assertEquals(1L, reciprocating.first)
        assertTrue(reciprocating.second.contains("+ reciprocidad 1 + confianza 0"))
    }

    @Test
    fun restoringRejectsUnknownParticipants() {
        assertThrows(IllegalArgumentException::class.java) {
            world(relationships = mapOf(Direction(1, 3) to Relationship(2)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            world(
                lastConversation = Conversation(
                    tick = 1,
                    topic = Topic.SHARING,
                    initiatorId = 1,
                    listenerId = 3,
                    initiatorFavorsIdeal = true,
                    listenerFavorsIdeal = false,
                    lastTieStarterId = null,
                )
            )
        }
    }

    companion object {
        private const val SEED = 42L
        private val ALBA_START = Cell(2, 3)
        private val BETWEEN = Cell(3, 3)
        private val BRUNO_START = Cell(4, 3)
        private val ALBA_TO_BRUNO = Direction(1, 2)
        private val BRUNO_TO_ALBA = Direction(2, 1)

        private fun view(world: WorldState): ColonySnapshot = world.snapshot().colony!!

        private fun person(colony: ColonySnapshot, id: Long): Colonist = colony.colonists.first { it.id == id }

        private fun building(type: BuildingType, cell: Cell): Building =
            Building(3, type, cell, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)

        private fun rationAt(cell: Cell): Map<Cell, ItemStack> =
            mapOf(cell to ItemStack(Resource.FOOD, 1))

        private fun colonist(
            id: Long,
            hunger: Int = 0,
            fatigue: Int = 0,
            sharing: Int? = null,
            role: Role = Role.FREE,
            scarcity: ScarcityMemory = ScarcityMemory.EMPTY,
        ): Colonist {
            val first = id == 1L
            val person = Colonist(
                id, if (first) "Alba" else "Bruno", if (first) ALBA_START else BRUNO_START,
                role, null, 0, Job.IDLE, hunger, ColonySnapshot.MAX_HEALTH, Job.IDLE,
                fatigue = fatigue, scarcity = scarcity,
            )
            if (sharing == null) return person
            return person.withScarcity(scarcity.withGenerosityAdjustment(sharing - person.sharingPredisposition(SEED)))
        }

        private fun rationWorld(
            sharing: Int,
            hungerGap: Int = 0,
            ration: Cell = BETWEEN,
            buildings: List<Building> = emptyList(),
            door: DoorState? = null,
            relationships: Map<Direction, Relationship> = emptyMap(),
            scarcity: ScarcityMemory = ScarcityMemory.EMPTY,
        ): WorldState {
            val hungry = ColonySnapshot.HUNGER_CRITICAL - 1
            return world(
                alba = colonist(1, hunger = hungry, sharing = sharing, scarcity = scarcity),
                bruno = colonist(2, hunger = hungry + hungerGap),
                buildings = buildings,
                door = door,
                piles = rationAt(ration),
                relationships = relationships,
                lastConversation = Conversation(
                    tick = 1,
                    topic = Topic.SHARING,
                    initiatorId = 1,
                    listenerId = 2,
                    initiatorFavorsIdeal = true,
                    listenerFavorsIdeal = true,
                    lastTieStarterId = 1,
                ),
            )
        }

        private fun world(
            alba: Colonist = colonist(1),
            bruno: Colonist = colonist(2),
            buildings: List<Building> = emptyList(),
            door: DoorState? = null,
            piles: Map<Cell, ItemStack> = emptyMap(),
            trees: Map<Cell, Tree> = emptyMap(),
            relationships: Map<Direction, Relationship> = emptyMap(),
            lastConversation: Conversation? = null,
            chronicle: List<ChronicleEntry> = emptyList(),
            others: List<Colonist> = emptyList(),
        ): WorldState {
            val colony = ColonySnapshot(
                trees, emptyMap(), piles, emptyMap(), buildings, listOf(alba, bruno) + others,
                doors = buildings.filter { it.layout().door != null }
                    .associate { it.id to (door ?: DoorState.HELD_OPEN) },
                relationships = relationships, lastConversation = lastConversation,
                chronicle = chronicle,
            )
            val map = MapSnapshot(8, 8, List(64) { Terrain.GRASS })
            return WorldState.restore(
                WorldSnapshot("Vínculos", lastConversation?.tick ?: 0, 4L + others.size, SEED, SEED, 1, map, emptyList(), colony)
            )
        }
    }
}
