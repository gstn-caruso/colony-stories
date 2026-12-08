package com.colonystories.simulation.colonists.mind

import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colonists.mind.MindState.FoodMemory
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldState.Companion.restore
import kotlin.math.min
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class ColonyMindTest {
    @Test
    fun anUnmarkedBushMakesSharingViableAndFeedsBothColonists() {
        val withBush = rationWorld(0, BUSH, MindState.EMPTY, 359, 359)
        val withoutRoute = rationWorld(0, BUSH, MindState.EMPTY, 359, 359)
        withoutRoute.schedule(1, SetTerrain(BUSH.x, BUSH.y, Terrain.WATER))
        withBush.advanceTicks(1)
        withoutRoute.advanceTicks(1)

        assertEquals(RationDecision.Status.PENDING, first(withBush).scarcity.lastDecision!!.status)
        assertEquals(JobReason.EMERGENCY_HARVEST, first(withBush).job.reason)
        assertTrue(first(withBush).mind.ration!!.conscious.contains("Comida visible"))
        assertTrue(first(withBush).mind.ration!!.calculation.contains("Ceder y recolectar 0"))
        assertEquals(RationDecision.Status.KEPT, first(withoutRoute).scarcity.lastDecision!!.status)

        withBush.advanceTicks(10)
        assertEquals(RationDecision.Status.SHARED, first(withBush).scarcity.lastDecision!!.status)
        assertTrue(first(withBush).hunger < ColonySnapshot.HUNGER_CRITICAL)
        assertTrue(
            withBush.snapshot().colony!!.colonists.last().hunger < ColonySnapshot.HUNGER_CRITICAL
        )
        assertEquals(3, withBush.snapshot().colony!!.unitsAt(BUSH, Resource.FOOD))
        assertFalse(withBush.snapshot().colony!!.bushes.containsKey(BUSH))
        assertTrue(first(withBush).mind.ration!!.outcome.contains("Recolectó 4 raciones"))
    }

    @Test
    fun aConsumedShareChangesWhetherTheSameColonistSharesTwoDaysLater() {
        val shared = rationWorld(0, BUSH, MindState.EMPTY, 359, 359)
        val kept = rationWorld(0, BUSH, MindState.EMPTY, 359, 359)
        kept.schedule(1, SetTerrain(BUSH.x, BUSH.y, Terrain.WATER))
        val later = 2 * WorldCalendar.TICKS_PER_DAY
        shared.advanceTicks(later.toLong())
        kept.advanceTicks(later.toLong())

        assertEquals(RationDecision.Status.SHARED, first(shared).scarcity.lastDecision!!.status)
        assertEquals(RationDecision.Status.KEPT, first(kept).scarcity.lastDecision!!.status)
        assertEquals(2, first(shared).generosity(SEED))
        assertEquals(1, first(kept).generosity(SEED))

        // Reset the turn order and match hunger and opportunity to isolate learned generosity.
        val controlHistory: ScarcityMemory = first(kept).scarcity.withDecision(null)
        val learnedHistory: ScarcityMemory = first(shared).scarcity.withDecision(null)
        assertEquals(
            controlHistory,
            learnedHistory.withGenerosityAdjustment(controlHistory.generosityAdjustment),
        )
        val learned: WorldState =
            rationWorld(
                later.toLong(),
                null,
                MindState.EMPTY,
                359,
                359,
                learnedHistory,
            )
        val control: WorldState =
            rationWorld(later.toLong(), null, MindState.EMPTY, 359, 359, controlHistory)
        learned.advanceTicks(1)
        control.advanceTicks(1)

        assertEquals(RationDecision.Status.PENDING, first(learned).scarcity.lastDecision!!.status)
        assertEquals(RationDecision.Status.KEPT, first(control).scarcity.lastDecision!!.status)
        assertEquals(
            ColonySnapshot.Action.EAT,
            learned.colony().snapshot().colonists.last().job.action,
        )
        assertEquals(ColonySnapshot.Action.EAT, first(control).job.action)
    }

    @Test
    fun recallsAnObservedSourceUntilTheMemoryExpires() {
        val remembered =
            MindState(
                listOf(FoodMemory(DISTANT_BUSH, 1)),
                MindState.EMPTY.duty,
                0,
                0,
                null,
                null,
                null,
            )
        val fresh = rationWorld(1, DISTANT_BUSH, remembered, 359, 359)
        val expired = rationWorld(120, DISTANT_BUSH, remembered, 359, 359)
        fresh.advanceTicks(1)
        expired.advanceTicks(1)

        assertEquals(DISTANT_BUSH, first(fresh).job.destination)
        assertEquals(JobReason.EMERGENCY_HARVEST, first(fresh).job.reason)
        assertTrue(first(fresh).mind.ration!!.preconscious.contains("Evocó la representación"))
        assertTrue(first(expired).mind.food.isEmpty())
        assertEquals(RationDecision.Status.KEPT, first(expired).scarcity.lastDecision!!.status)
    }

    @Test
    fun losingTheBushDoesNotUndoTheOtherColonistsMeal() {
        val world = rationWorld(0, BUSH, MindState.EMPTY, 359, 359)
        world.advanceTicks(1)
        world.schedule(2, SetTerrain(BUSH.x, BUSH.y, Terrain.WATER))
        world.advanceTicks(9)

        assertEquals(RationDecision.Status.SHARED, first(world).scarcity.lastDecision!!.status)
        assertNotEquals(JobReason.EMERGENCY_HARVEST, first(world).job.reason)
        assertTrue(first(world).mind.ration!!.outcome.contains("Perdió la ruta"))
        assertEquals(0, world.snapshot().colony!!.unitsAt(RATION, Resource.FOOD))
    }

    @Test
    fun urgentHungerOverridesSharingAndGuiltActsOnlyAfterEating() {
        val urgent = rationWorld(0, BUSH, MindState.EMPTY, 479, 480)
        urgent.advanceTicks(1)
        assertEquals(RationDecision.Status.KEPT, first(urgent).scarcity.lastDecision!!.status)
        assertEquals(0, first(urgent).mind.solidarityGuiltTick)
        urgent.advanceTicks(1)
        assertEquals(2, first(urgent).mind.solidarityGuiltTick)

        val guilty =
            MindState(mutableListOf<FoodMemory>(), MindState.EMPTY.duty, 1, 0, null, null, null)
        val share = rationWorld(1, null, guilty, 359, 359)
        val keep = rationWorld(1, null, MindState.EMPTY, 359, 359)
        share.advanceTicks(1)
        keep.advanceTicks(1)
        assertEquals(RationDecision.Status.PENDING, first(share).scarcity.lastDecision!!.status)
        assertEquals(RationDecision.Status.KEPT, first(keep).scarcity.lastDecision!!.status)
        assertTrue(first(share).mind.ration!!.unconscious.contains("culpa inconsciente 1"))
        share.advanceTicks(3)
        assertEquals(0, first(share).mind.solidarityGuiltTick)
    }

    @Test
    fun hungerMakesHarvestingWinOverACloserQuarryJob() {
        val sated = workWorld(0)
        val hungry = workWorld(ColonySnapshot.HUNGER_CRITICAL / 2 - 1)
        sated.advanceTicks(1)
        hungry.advanceTicks(1)

        assertEquals(ColonySnapshot.Action.QUARRY, first(sated).job.action)
        assertEquals(ColonySnapshot.Action.HARVEST, first(hungry).job.action)
        assertTrue(first(hungry).mind.work!!.calculation.contains("presión por comer 1"))
    }

    @Test
    fun theRepressedWishReturnsAsHarvestingEvenAfterHungerHasSubsided() {
        val dispute: WorldState =
            rationWorld(0, null, MindState.EMPTY, 419, 419, ScarcityMemory.EMPTY)
        dispute.advanceTicks(4)
        val donor: Colonist = first(dispute)
        assertEquals(RationDecision.Status.SHARED, donor.scarcity.lastDecision!!.status)
        assertEquals(1, donor.mind.dynamics.repressionTick)
        assertFalse(donor.mind.ration!!.conscious.contains("guardar la ración para sí"))
        assertTrue(donor.mind.ration.outcome.contains("El yo reprimió la representación"))

        val control: WorldState = workWorld(0, 4, MindState.EMPTY, 0)
        val returns: WorldState = workWorld(0, 4, donor.mind, 0)
        val abundance: WorldState = workWorld(0, 4, donor.mind, 2)
        control.advanceTicks(1)
        returns.advanceTicks(1)
        abundance.advanceTicks(1)
        assertEquals(ColonySnapshot.Action.QUARRY, first(control).job.action)
        assertEquals(ColonySnapshot.Action.QUARRY, first(abundance).job.action)
        assertEquals(ColonySnapshot.Action.HARVEST, first(returns).job.action)
        assertEquals(BUSH, first(returns).mind.dynamics.substitutionTarget)
        assertTrue(
            first(returns)
                .mind
                .work!!
                .calculation
                .contains("presión por comer 0 + retorno de lo reprimido 2")
        )

        val interrupted = restore(returns.snapshot())
        interrupted.schedule(6, SetTerrain(BUSH.x, BUSH.y, Terrain.WATER))
        interrupted.advanceTicks(1)
        assertNull(first(interrupted).mind.dynamics.substitutionTarget)
        assertEquals(1, first(interrupted).mind.dynamics.repressionTick)

        var tick = 0
        while (tick < 10 && first(returns).mind.dynamics.repressionTick != 0L) {
            returns.advanceTicks(1)
            tick++
        }
        assertEquals(0, first(returns).mind.dynamics.repressionTick)
        assertTrue(first(returns).mind.work!!.outcome.contains("salida sustitutiva"))
    }

    @Test
    fun identifyingWithTheGiverChangesTheRecipientsIdealAfterTheSecondConsumedShare() {
        val firstDispute: WorldState =
            rationWorld(0, null, MindState.EMPTY, 359, 359, ScarcityMemory.EMPTY)
        firstDispute.advanceTicks(4)
        val recipient: Colonist = firstDispute.colony().snapshot().colonists.last()
        assertEquals(1, recipient.scarcity.sharesReceived.get(1L))
        assertEquals(1, recipient.generosity(SEED))
        assertEquals(0, recipient.mind.dynamics.identificationFigure)

        // Bruno takes his ordinary turn, then Alba is the chooser again.
        val interveningDispute: WorldState = repeatDispute(firstDispute, 359, 479)
        interveningDispute.advanceTicks(4)
        val nextShare: WorldState = repeatDispute(interveningDispute, 359, 359)
        nextShare.advanceTicks(1)
        assertEquals(RationDecision.Status.PENDING, first(nextShare).scarcity.lastDecision!!.status)
        assertEquals(
            0,
            nextShare.colony().snapshot().colonists.last().mind.dynamics.identificationFigure,
        )

        nextShare.advanceTicks(3)
        val identified: Colonist = nextShare.colony().snapshot().colonists.last()
        assertEquals(2, identified.scarcity.sharesReceived.get(1L))
        assertEquals(1, identified.mind.dynamics.identificationFigure)
        assertEquals(2, identified.generosity(SEED))
        assertEquals(recipient.boldness(SEED) + 1, identified.boldness(SEED))
        val helpedAgain = identified.receiveShare(1, SEED, nextShare.snapshot().tick + 1)
        assertEquals(identified.boldness(SEED), helpedAgain.boldness(SEED))
    }

    @Test
    fun finishingWorkAfterPostponingSleepReinforcesDutyOnce() {
        val destination = Cell(3, 2)
        val world: WorldState = restWorld(Cell(7, 2), destination)
        val initialDuty: Int = first(world).duty(SEED)
        world.advanceTicks(1)

        assertEquals(ColonySnapshot.Action.DELIVER, first(world).job.action)
        assertTrue(first(world).mind.rest!!.outcome.contains("Postergó"))
        world.advanceTicks(4)
        assertEquals(min(3, initialDuty + 1), first(world).duty(SEED))
        assertTrue(first(world).mind.duty.learned)
        assertTrue(first(world).mind.rest!!.outcome.contains("Se reforzó el ideal"))
        world.advanceTicks(25)
        assertFalse(first(world).mind.duty.learned)
        assertEquals(min(3, initialDuty + 1), first(world).duty(SEED))
    }

    @Test
    fun reachingBedWithAnUnfinishedCommitmentCreatesGuiltAndFinishingClearsIt() {
        val destination = Cell(0, 2)
        val world: WorldState = restWorld(Cell(14, 2), destination)
        val initialDuty: Int = first(world).duty(SEED)
        world.advanceTicks((5 * initialDuty + 1).toLong())

        assertEquals(ColonySnapshot.Action.REST, first(world).job.action)
        assertEquals(0, first(world).mind.duty.guiltTick)
        var tick = 0
        while (tick < 20 && first(world).mind.duty.guiltTick == 0L) {
            world.advanceTicks(1)
            tick++
        }
        assertTrue(first(world).mind.duty.guiltTick > 0)
        assertTrue(first(world).mind.rest!!.outcome.contains("despertó culpa"))
        world.advanceTicks(40)
        assertEquals(2, world.snapshot().colony!!.unitsAt(destination, Resource.WOOD))
        assertEquals(0, first(world).mind.duty.guiltTick)
        assertEquals(initialDuty, first(world).duty(SEED))
    }

    companion object {
        private val FIRST = Cell(1, 2)
        private val SECOND = Cell(4, 2)
        private val RATION = Cell(2, 2)
        private val BUSH = Cell(7, 2)
        private val DISTANT_BUSH = Cell(9, 2)
        private const val WIDTH = 16
        private const val HEIGHT = 12
        private const val SEED: Long = 5

        private fun rationWorld(
            tick: Long,
            bush: Cell?,
            mind: MindState,
            firstHunger: Int,
            secondHunger: Int,
            scarcity: ScarcityMemory = ScarcityMemory.EMPTY.withGenerosityAdjustment(-1),
        ): WorldState {
            val first =
                Colonist(
                    1,
                    "Alba",
                    FIRST,
                    ColonySnapshot.Role.FREE,
                    null,
                    0,
                    Job.IDLE,
                    firstHunger,
                    ColonySnapshot.MAX_HEALTH,
                    Job.IDLE,
                    emptyMap(),
                    0,
                    0,
                    scarcity,
                    mind,
                )
            val second =
                Colonist(
                    2,
                    "Bruno",
                    SECOND,
                    ColonySnapshot.Role.FREE,
                    null,
                    0,
                    Job.IDLE,
                    secondHunger,
                    ColonySnapshot.MAX_HEALTH,
                    Job.IDLE,
                )
            val bushes: Map<Cell, Bush> =
                if (bush == null) emptyMap() else mapOf(bush to Bush(false, 4))
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    bushes,
                    mapOf(RATION to ItemStack(Resource.FOOD, 1)),
                    emptyMap(),
                    mutableListOf<Building>(),
                    listOf(first, second),
                )
            return world(tick, colony)
        }

        private fun workWorld(
            hunger: Int,
            tick: Long = 0,
            mind: MindState = MindState.EMPTY,
            availableMeals: Int = 0,
        ): WorldState {
            val worker =
                Colonist(
                    1,
                    "Alba",
                    FIRST,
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
                    ScarcityMemory.EMPTY,
                    mind,
                )
            val piles: Map<Cell, ItemStack> =
                if (availableMeals == 0) emptyMap()
                else
                    mapOf(
                        FIRST.plus(0, 1) to ItemStack(Resource.FOOD, availableMeals),
                    )
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    mapOf(BUSH to Bush(true, 4)),
                    piles,
                    emptyMap(),
                    mutableListOf<Building>(),
                    listOf(worker, resident()),
                    emptyMap(),
                    emptyMap(),
                    mapOf(Cell(3, 2) to Rock(true, 0)),
                    emptyMap(),
                    emptyMap(),
                    mutableListOf<PendingReturn>(),
                    emptyMap(),
                )
            return world(tick, colony)
        }

        private fun repeatDispute(
            previous: WorldState,
            firstHunger: Int,
            secondHunger: Int,
        ): WorldState {
            val snapshot = previous.snapshot()
            val colonists: List<Colonist> = snapshot.colony!!.colonists
            val first: Colonist = returnsToRation(colonists.first(), FIRST, firstHunger)
            val second: Colonist = returnsToRation(colonists.last(), SECOND, secondHunger)
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    emptyMap(),
                    mapOf(RATION to ItemStack(Resource.FOOD, 1)),
                    emptyMap(),
                    mutableListOf<Building>(),
                    listOf(first, second),
                )
            return world(snapshot.tick, colony)
        }

        private fun returnsToRation(person: Colonist, cell: Cell, hunger: Int): Colonist {
            return Colonist(
                person.id,
                person.name,
                cell,
                ColonySnapshot.Role.FREE,
                null,
                0,
                Job.IDLE,
                hunger,
                ColonySnapshot.MAX_HEALTH,
                Job.IDLE,
                emptyMap(),
                person.boldnessAdjustment,
                0,
                person.scarcity,
                person.mind,
            )
        }

        private fun restWorld(origin: Cell, destination: Cell): WorldState {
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
                Job(ColonySnapshot.Action.DELIVER, 0, null, destination, 2)
                    .withReason(JobReason.OWN_PROFESSION)
            val worker =
                Colonist(
                    1,
                    "Alba",
                    origin,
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
            val colony =
                ColonySnapshot(
                    emptyMap(),
                    emptyMap(),
                    emptyMap(),
                    mapOf(destination to Stockpile.WOOD),
                    listOf(cabin),
                    listOf(worker, resident()),
                )
            return world(0, colony)
        }

        private fun world(tick: Long, colony: ColonySnapshot): WorldState {
            val map =
                MapSnapshot(
                    WIDTH,
                    HEIGHT,
                    List(WIDTH * HEIGHT) { Terrain.GRASS },
                )
            return restore(
                WorldSnapshot(
                    "Mente",
                    tick,
                    4,
                    SEED,
                    SEED,
                    1,
                    map,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        }

        private fun first(world: WorldState): Colonist {
            return world.snapshot().colony!!.colonists.first()
        }

        private fun resident(): Colonist {
            val walking = Job(ColonySnapshot.Action.MOVE, 0, null, Cell(13, 10), 0)
            return Colonist(2, "Bruno", Cell(14, 10), ColonySnapshot.Role.FREE, 0, walking)
        }
    }
}
