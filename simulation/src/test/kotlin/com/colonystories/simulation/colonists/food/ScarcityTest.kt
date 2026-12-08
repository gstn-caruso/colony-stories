package com.colonystories.simulation.colonists.food

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.restore
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class ScarcityTest {
    @Test
    fun receivingAConsumedShareChangesTheNextDecisionAtTheSameHunger() {
        val hungry = ColonySnapshot.HUNGER_CRITICAL - 1
        var alba: Colonist = person(1, hungry, ScarcityMemory.EMPTY)
        val bruno: Colonist = person(2, hungry, ScarcityMemory.EMPTY)
        val first: WorldState = world(5, 0, ONE_RATION, alba, bruno)
        first.advanceTicks(1)
        assertEquals(RationDecision.Status.PENDING, decision(first, 1)!!.status)
        assertEquals(2, person(first, 1).generosity(5))
        assertEquals(ColonySnapshot.Action.EAT, person(first, 2).job.action)
        assertTrue(person(first, 2).scarcity.sharesReceived.isEmpty())

        first.advanceTicks(20)
        assertEquals(RationDecision.Status.SHARED, decision(first, 1)!!.status)
        assertEquals(2, decision(first, 1)!!.generosity)
        assertEquals(3, person(first, 1).generosity(5))
        assertEquals(1, person(first, 2).generosity(5))
        assertEquals(0, first.snapshot().colony!!.unitsAt(RATION, Resource.FOOD))
        assertEquals(mapOf(1L to 1), person(first, 2).scarcity.sharesReceived)

        val tick = first.snapshot().tick
        alba = person(1, hungry, person(first, 1).scarcity)
        val baseline: WorldState = world(5, tick, ONE_RATION, alba, bruno)
        val learned: WorldState =
            world(5, tick, ONE_RATION, alba, person(2, hungry, person(first, 2).scarcity))
        baseline.advanceTicks(1)
        learned.advanceTicks(1)

        assertEquals(RationDecision.Status.KEPT, decision(baseline, 2)!!.status)
        assertEquals(ColonySnapshot.Action.EAT, person(baseline, 2).job.action)
        assertEquals(RationDecision.Status.PENDING, decision(learned, 2)!!.status)
        assertEquals(1, decision(learned, 2)!!.reciprocityBonus)
        assertEquals(ColonySnapshot.Action.EAT, person(learned, 1).job.action)
    }

    @Test
    fun hungerIsRememberedOncePerEpisodeAndChangesTheDecisionUntilItExpires() {
        val alba: Colonist = person(1, ColonySnapshot.MAX_HUNGER - 1, ScarcityMemory.EMPTY)
        val bruno: Colonist = person(2, ColonySnapshot.HUNGER_CRITICAL + 59, ScarcityMemory.EMPTY)
        val starving: WorldState = Companion.world(42, 0, emptyMap(), alba, bruno)
        starving.advanceTicks(25)
        val memory: ScarcityMemory = person(starving, 1).scarcity
        assertEquals(listOf(1L), memory.maximumHungerTicks)
        assertEquals(1, person(starving, 1).generosity(42))
        assertEquals(alba.boldness(42) - 1, person(starving, 1).boldness(42))

        val recovered: Colonist = person(1, ColonySnapshot.HUNGER_CRITICAL - 1, memory)
        val lifetime = (12 * WorldCalendar.TICKS_PER_DAY).toLong()
        val recent: WorldState = world(42, lifetime - 1, ONE_RATION, recovered, bruno)
        val expired: WorldState = world(42, lifetime, ONE_RATION, recovered, bruno)
        recent.advanceTicks(1)
        expired.advanceTicks(1)

        assertEquals(RationDecision.Status.KEPT, decision(recent, 1)!!.status)
        assertEquals(1, decision(recent, 1)!!.hungerPenalty)
        assertEquals(RationDecision.Status.PENDING, decision(expired, 1)!!.status)
        assertEquals(0, decision(expired, 1)!!.hungerPenalty)
        assertEquals(1, decision(expired, 1)!!.generosity)
    }

    @Test
    fun aColonistAtZeroGenerosityCanShareAgainAfterTheOtherHelps() {
        val hungry = ColonySnapshot.HUNGER_CRITICAL - 1
        val starving: WorldState =
            Companion.world(
                5,
                0,
                emptyMap(),
                person(1, hungry, ScarcityMemory.EMPTY),
                person(2, ColonySnapshot.MAX_HUNGER - 1, ScarcityMemory.EMPTY),
            )
        starving.advanceTicks(25)
        val brunosScarcity: ScarcityMemory = person(starving, 2).scarcity
        assertEquals(0, person(starving, 2).generosity(5))

        val expiredTick = (1 + 12 * WorldCalendar.TICKS_PER_DAY).toLong()
        val receiving: WorldState =
            world(
                5,
                expiredTick,
                ONE_RATION,
                person(1, hungry, ScarcityMemory.EMPTY),
                person(2, hungry, brunosScarcity),
            )
        receiving.advanceTicks(20)
        assertEquals(RationDecision.Status.SHARED, decision(receiving, 1)!!.status)
        assertEquals(0, person(receiving, 2).generosity(5))

        val nextTick = receiving.snapshot().tick
        val alba: Colonist = person(1, hungry + 60, person(receiving, 1).scarcity)
        val baseline: WorldState =
            world(5, nextTick, ONE_RATION, alba, person(2, hungry, brunosScarcity))
        val reciprocating: WorldState =
            world(
                5,
                nextTick,
                ONE_RATION,
                alba,
                person(2, hungry, person(receiving, 2).scarcity),
            )
        baseline.advanceTicks(1)
        reciprocating.advanceTicks(1)
        assertEquals(RationDecision.Status.KEPT, decision(baseline, 2)!!.status)
        assertEquals(RationDecision.Status.PENDING, decision(reciprocating, 2)!!.status)
        assertEquals(0, decision(reciprocating, 2)!!.generosity)
        assertEquals(1, decision(reciprocating, 2)!!.reciprocityBonus)

        reciprocating.advanceTicks(20)
        assertEquals(RationDecision.Status.SHARED, decision(reciprocating, 2)!!.status)
        assertEquals(1, person(reciprocating, 2).generosity(5))
    }

    @Test
    fun maximumHungerHistoryKeepsOnlyTheEightMostRecentEpisodes() {
        var memory = ScarcityMemory.EMPTY
        for (tick in 1..9) memory = memory.rememberHunger(tick.toLong())
        assertEquals(listOf(2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L), memory.maximumHungerTicks)
        assertEquals(2, memory.hungerPenalty(9))
    }

    @Test
    fun losingTheRecipientsRouteCancelsTheShareWithoutConsumingTheTurnOrTeachingEitherColonist() {
        val hungry = ColonySnapshot.HUNGER_CRITICAL - 1
        val world: WorldState =
            world(
                42,
                0,
                ONE_RATION,
                person(1, hungry, ScarcityMemory.EMPTY),
                person(2, hungry, ScarcityMemory.EMPTY),
            )
        world.schedule(2, SetTerrain(RATION.x, RATION.y, Terrain.WATER))
        world.schedule(3, SetTerrain(RATION.x, RATION.y, Terrain.GRASS))
        world.advanceTicks(2)

        assertEquals(RationDecision.Status.CANCELLED, decision(world, 1)!!.status)
        assertEquals(1, world.snapshot().colony!!.unitsAt(RATION, Resource.FOOD))
        assertEquals(ColonySnapshot.Action.IDLE, person(world, 2).job.action)
        assertTrue(person(world, 2).scarcity.sharesReceived.isEmpty())
        assertEquals(2, person(world, 1).generosity(42))

        world.advanceTicks(1)
        assertEquals(RationDecision.Status.PENDING, decision(world, 1)!!.status)
        assertEquals(3, decision(world, 1)!!.tick)
        assertNull(decision(world, 2))
        world.advanceTicks(20)
        assertEquals(RationDecision.Status.SHARED, decision(world, 1)!!.status)
        assertEquals(3, person(world, 1).generosity(42))
        assertEquals(mapOf(1L to 1), person(world, 2).scarcity.sharesReceived)
    }

    @Test
    fun foodReservationsFollowTheUsualOrderWhenThereIsMoreThanOneFreeRation() {
        val meals: Map<Cell, ItemStack> =
            mapOf(RATION to ItemStack(Resource.FOOD, 2))
        val world: WorldState =
            world(
                42,
                0,
                meals,
                person(1, ColonySnapshot.HUNGER_CRITICAL - 1, ScarcityMemory.EMPTY),
                person(2, ColonySnapshot.HUNGER_CRITICAL - 1, ScarcityMemory.EMPTY),
            )
        world.advanceTicks(1)

        assertEquals(ColonySnapshot.Action.EAT, person(world, 1).job.action)
        assertEquals(ColonySnapshot.Action.EAT, person(world, 2).job.action)
        assertNull(decision(world, 1))
        assertNull(decision(world, 2))
    }

    @Test
    fun sharingFactorsUseUpdatedHungerAndTheUrgentLimitWinsEvenWithMaximumBonuses() {
        val memory = ScarcityMemory(mutableListOf<Long>(), mapOf(2L to 5), null)
        val other: Colonist = person(2, 539, ScarcityMemory.EMPTY)
        val world: WorldState = world(42, 0, ONE_RATION, person(1, 479, memory), other)
        world.advanceTicks(1)

        val decision: RationDecision? = decision(world, 1)
        assertEquals(RationDecision.Status.KEPT, decision!!.status)
        assertEquals(2, decision.sharingBonus)
        assertEquals(2, decision.reciprocityBonus)
        assertTrue(decision.otherHungrier)
        assertTrue(decision.urgent)
        assertEquals(ColonySnapshot.Action.EAT, person(world, 1).job.action)
    }

    companion object {
        private val RATION = Cell(8, 5)
        private val ONE_RATION: Map<Cell, ItemStack> =
            mapOf(RATION to ItemStack(Resource.FOOD, 1))

        private fun decision(world: WorldState, id: Int): RationDecision? {
            return person(world, id).scarcity.lastDecision
        }

        private fun person(world: WorldState, id: Int): Colonist {
            return world.snapshot().colony!!.colonists.get(id - 1)
        }

        private fun person(id: Int, hunger: Int, memory: ScarcityMemory): Colonist {
            return Colonist(
                id.toLong(),
                "Colono " + id,
                Cell(id, 2),
                ColonySnapshot.Role.FREE,
                null,
                0,
                Job.IDLE,
                hunger,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
                emptyMap(),
                0,
                0,
                memory,
            )
        }

        private fun world(
            seed: Long,
            tick: Long,
            piles: Map<Cell, ItemStack>,
            vararg people: Colonist,
        ): WorldState {
            val map = MapSnapshot(12, 8, List(96) { Terrain.GRASS })
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    emptyMap(),
                    piles,
                    emptyMap(),
                    mutableListOf<Building>(),
                    listOf(*people),
                )
            return restore(
                WorldSnapshot(
                    "Escasez",
                    tick,
                    3,
                    seed,
                    seed,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        }
    }
}
