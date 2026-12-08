package com.colonystories.simulation.colony.work

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.colony.social.Relationship
import com.colonystories.simulation.colony.social.Relationship.Direction
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.production.FoodPlot.Companion.start
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradeRelations
import com.colonystories.simulation.economy.trade.TradeRoute
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.economy.trade.TradePolitics.Reaction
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

internal class ColonyIntentionsTest {
    @Test
    fun matchingInterestsAndOpportunitiesCanProduceDifferentIntentions() {
        val alba: Colonist = colonist(1, ColonySnapshot.Role.LUMBER)
        val bruno: Colonist = colonist(2, ColonySnapshot.Role.LUMBER)
        val competingProfessions = setOf(Role.GATHER, Role.LUMBER, Role.FARM, Role.HAUL, Role.BUILD)
        assertEquals(
            alba.professionInterests(BOLDNESS_TEST_SEED).filterKeys { it in competingProfessions },
            bruno.professionInterests(BOLDNESS_TEST_SEED).filterKeys { it in competingProfessions },
        )
        assertEquals(1, alba.boldness(BOLDNESS_TEST_SEED))
        assertEquals(3, bruno.boldness(BOLDNESS_TEST_SEED))
        val world =
            world(
                listOf(alba, bruno),
                mapOf(
                    TREE to Tree(true, 0),
                    Cell(4, 5) to Tree(true, 0),
                ),
                emptyMap(),
                emptyMap(),
                readyCrop(),
                BOLDNESS_TEST_SEED,
            )

        world.advanceTicks(1)

        val colony = world.snapshot().colony!!
        assertEquals(2, colony.occupiedSlots(ColonySnapshot.Role.LUMBER))
        assertEquals(ColonySnapshot.Action.CHOP, colony.colonists.first().job.action)
        assertEquals(JobReason.OWN_PROFESSION, colony.colonists.first().job.reason)
        val choosingTheCrop: Colonist = colony.colonists.last()
        assertEquals(ColonySnapshot.Action.HARVEST, choosingTheCrop.job.action)
        assertEquals(JobReason.PREFERRED_WORK, choosingTheCrop.job.reason)
    }

    @Test
    fun cropReadinessChangesOpportunitiesWithoutChangingTheRule() {
        val bruno: Colonist = colonist(2, ColonySnapshot.Role.LUMBER)
        val people: List<Colonist> = listOf(colonist(1, ColonySnapshot.Role.LUMBER), bruno)
        val trees: Map<Cell, Tree> =
            mapOf(TREE to Tree(true, 0), Cell(4, 5) to Tree(true, 0))
        val growing: Map<Cell, FoodPlot> =
            mapOf(CROP to start(FoodPlot.Kind.VEGETABLE))
        val beforeHarvest =
            world(people, trees, emptyMap(), emptyMap(), growing, BOLDNESS_TEST_SEED)
        val atHarvest =
            world(people, trees, emptyMap(), emptyMap(), readyCrop(), BOLDNESS_TEST_SEED)

        beforeHarvest.advanceTicks(1)
        atHarvest.advanceTicks(1)

        assertEquals(
            ColonySnapshot.Action.CHOP,
            beforeHarvest.snapshot().colony!!.colonists.last().job.action,
        )
        assertEquals(
            ColonySnapshot.Action.HARVEST,
            atHarvest.snapshot().colony!!.colonists.last().job.action,
        )
    }

    @Test
    fun finishingWorkBeforeRestChangesTheSameJobChoiceTwoDaysLater() {
        val later = 2 * WorldCalendar.TICKS_PER_DAY
        val finishedNormally: Colonist = finishLumberBeforeRest(0, later)
        val postponedSleep: Colonist =
            finishLumberBeforeRest(ColonySnapshot.FATIGUE_REST_THRESHOLD - 2, later)
        assertEquals(finishedNormally.experience, postponedSleep.experience)
        assertEquals(
            finishedNormally.boldness(BOLDNESS_TEST_SEED),
            postponedSleep.boldness(BOLDNESS_TEST_SEED),
        )
        assertEquals(1, finishedNormally.duty(BOLDNESS_TEST_SEED))
        assertEquals(2, postponedSleep.duty(BOLDNESS_TEST_SEED))
        assertEquals(0, finishedNormally.mind.dutyGuilt(later.toLong()))
        assertEquals(0, postponedSleep.mind.dutyGuilt(later.toLong()))

        // Give the same colonist identical work and needs. Carry over only the history each run
        // produced.
        val alba: Colonist = colonist(1, ColonySnapshot.Role.LUMBER)
        val bruno: Colonist = colonist(2, ColonySnapshot.Role.LUMBER)
        val trees: Map<Cell, Tree> =
            mapOf(TREE to Tree(true, 0), Cell(4, 5) to Tree(true, 0))
        val control: WorldState =
            Companion.world(
                listOf(alba, bruno.withMind(finishedNormally.mind)),
                trees,
                emptyMap(),
                emptyMap(),
                readyCrop(),
                BOLDNESS_TEST_SEED,
                later.toLong(),
            )
        val learned: WorldState =
            Companion.world(
                listOf(alba, bruno.withMind(postponedSleep.mind)),
                trees,
                emptyMap(),
                emptyMap(),
                readyCrop(),
                BOLDNESS_TEST_SEED,
                later.toLong(),
            )
        control.advanceTicks(1)
        learned.advanceTicks(1)

        assertEquals(
            ColonySnapshot.Action.HARVEST,
            control.colony().snapshot().colonists.last().job.action,
        )
        val dutiful: Colonist = learned.colony().snapshot().colonists.last()
        assertEquals(ColonySnapshot.Action.CHOP, dutiful.job.action)
        assertTrue(dutiful.mind.work!!.calculation.contains("ideal del oficio 2"))
    }

    @Test
    fun freeColonistsBreakInterestTiesByExperienceDistanceAndProfessionOrder() {
        // Both Agricultura and Transporte are equally appealing in this seed.
        val experienced =
            Colonist(
                1,
                "Alba",
                START,
                ColonySnapshot.Role.FREE,
                null,
                0,
                Job.IDLE,
                0,
                100,
                Job.IDLE,
                mapOf(ColonySnapshot.Role.FARM to 1),
            )
        assertEquals(ColonySnapshot.Action.HARVEST, firstChoice(experienced, SOURCE))
        assertEquals(
            ColonySnapshot.Action.PICK_UP,
            firstChoice(colonist(1, ColonySnapshot.Role.FREE), SOURCE),
        )
        assertEquals(
            ColonySnapshot.Action.HARVEST,
            firstChoice(colonist(1, ColonySnapshot.Role.FREE), CROP.plus(1, -1)),
        )
    }

    @Test
    fun trustCanMakeAColonistChooseOrAvoidWorkingNearTheSamePerson() {
        val neighbor = colonist(2, Role.FREE).move(CROP.plus(0, -1))
        fun choose(trust: Int, farmExperience: Int = 0, other: Colonist = neighbor): Colonist {
            val worker = colonist(1, Role.FREE).gainExperience(Role.FARM, farmExperience)
            val world = world(
                listOf(worker, other),
                emptyMap(),
                mapOf(SOURCE to ItemStack(Resource.WOOD, 4)),
                mapOf(STORAGE to Stockpile.WOOD),
                readyCrop(),
                relationships = mapOf(Direction(worker.id, other.id) to Relationship(trust)),
            )
            world.advanceTicks(1)
            return first(world)
        }

        assertEquals(Action.PICK_UP, choose(0).job.action)
        val trusting = choose(1)
        assertEquals(Action.HARVEST, trusting.job.action)
        assertTrue(checkNotNull(trusting.mind.work).calculation.contains("+ compañía de confianza 1"))

        assertEquals(Action.HARVEST, choose(0, farmExperience = 1).job.action)
        val wary = choose(-1, farmExperience = 1)
        assertEquals(Action.PICK_UP, wary.job.action)
        assertTrue(checkNotNull(wary.mind.work).calculation.contains("− compañía tensa 1"))

        val farAway = Cell(11, 7)
        val errand = Job(Action.MOVE, 0, null, Cell(10, 7), 0)
        val colleague = neighbor.takeProfession(Role.FARM).move(farAway).assign(errand)
        assertEquals(Action.PICK_UP, choose(0, other = colleague).job.action)
        assertEquals(Action.HARVEST, choose(1, other = colleague).job.action)
    }

    @Test
    fun angryColonistHarvestsInsteadOfLoadingTheNextShipment() {
        val depot = Building(3, BuildingType.DEPOT, Cell(4, 4), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val post = Building(4, BuildingType.TRADE_POST, Cell(10, 6), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val anger = Reaction(tick = 10, colonistId = 1, kind = Reaction.Kind.ANGER)
        val control = tradingWork(listOf(depot, post), null, tick = 11)
        val angry = tradingWork(listOf(depot, post), anger, tick = 11)

        control.advanceTicks(1)
        angry.advanceTicks(1)

        assertEquals(Action.PICK_UP, first(control).job.action)
        assertEquals(post.id, first(control).job.buildingId)
        assertEquals(Action.HARVEST, first(angry).job.action)
        val trace = checkNotNull(first(angry).mind.work)
        assertTrue(trace.calculation.contains("− enojo por el trueque 3"))
        assertTrue(trace.calculation.contains("+ enojo por el trueque 4"))
    }

    @Test
    fun concernMakesLoadingForJuncoLessAttractiveDuringTheProtest() {
        val depot = Building(3, BuildingType.DEPOT, Cell(4, 4), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val post = Building(4, BuildingType.TRADE_POST, Cell(10, 6), 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)
        val sites = listOf(depot, post)
        val concern = Reaction(tick = 10, colonistId = 1, kind = Reaction.Kind.JUNCO_CONCERN)
        val partner = TradePartner.PASO_DEL_JUNCO
        val protest = TradeConflict(tension = TradeConflict.Tension.PROTEST, coolsAt = 610, juncoDispatches = 1)
        val control = tradingWork(sites, null, 11, partner, protest)
        val concerned = tradingWork(sites, concern, 11, partner, protest)
        val afterProtest = tradingWork(sites, concern, 11, partner)

        for (world in listOf(control, concerned, afterProtest)) world.advanceTicks(1)

        assertEquals(Action.PICK_UP, first(control).job.action)
        assertEquals(Action.HARVEST, first(concerned).job.action)
        assertTrue(checkNotNull(first(concerned).mind.work).calculation.contains("− preocupación por el trueque 3"))
        assertEquals(Action.PICK_UP, first(afterProtest).job.action)
    }

    @Test
    fun joyfulColonistBuildsInsteadOfHarvestingUntilTheReactionWearsOff() {
        val cabin = Building(3, BuildingType.CABIN, Cell(8, 4), 0, false, 8, 0, ColonySnapshot.FULL_CONDITION)
        val joy = Reaction(tick = 10, colonistId = 1, kind = Reaction.Kind.JOY, building = BuildingType.CABIN)
        val control = tradingWork(listOf(cabin), null, tick = 11)
        val joyful = tradingWork(listOf(cabin), joy, tick = 11)
        val later = tradingWork(listOf(cabin), joy, tick = joy.tick + TradePolitics.BEHAVIOR_DURATION - 1)

        for (world in listOf(control, joyful, later)) world.advanceTicks(1)

        assertEquals(Action.HARVEST, first(control).job.action)
        assertEquals(Action.WORK, first(joyful).job.action)
        assertEquals(cabin.id, first(joyful).job.buildingId)
        assertTrue(checkNotNull(first(joyful).mind.work).calculation.contains("+ alegría por el trueque 3"))
        assertEquals(Action.HARVEST, first(later).job.action)
        assertFalse(checkNotNull(first(later).mind.work).calculation.contains("alegría"))
    }

    private fun tradingWork(
        buildings: List<Building>,
        reaction: Reaction?,
        tick: Long,
        partner: TradePartner = TradePartner.VALLE_DEL_SAUCE,
        conflict: TradeConflict = TradeConflict(),
    ): WorldState {
        val depot = buildings.firstOrNull { it.type == BuildingType.DEPOT }
        val post = buildings.firstOrNull { it.type == BuildingType.TRADE_POST }
        val food = if (depot == null) emptyMap() else mapOf(Cell(5, 5) to ItemStack(Resource.FOOD, 8))
        val alba = colonist(1, Role.FREE).gainExperience(Role.HAUL, 1)
        val colony = ColonySnapshot(
            trees = emptyMap(),
            bushes = emptyMap(),
            piles = food,
            stockpiles = emptyMap(),
            buildings = buildings,
            colonists = listOf(alba, colonist(2, Role.FREE)),
            foodPlots = readyCrop(),
            tradePact = post?.let { TradePact(it.id, partner = partner) },
            tradeRelations = TradeRelations(
                valleyDispatched = partner == TradePartner.PASO_DEL_JUNCO,
                embargo = if (partner == TradePartner.PASO_DEL_JUNCO) TradeEmbargo(0) else null,
                conflict = conflict,
                routes = if (post == null) emptyMap() else mapOf(post.id to TradeRoute(partner)),
            ),
            tradePolitics = TradePolitics(emptyList(), listOfNotNull(reaction), departure = null),
        )
        return world(colony, MATCHING_INTERESTS_SEED, tick, nextId = 5)
    }

    @Test
    fun aTransportOutcomeCountsOnceAndABlockedDeliveryKeepsTheCargo() {
        for (blockDelivery in mutableListOf<Boolean>(false, true)) {
            val world =
                world(
                    listOf(
                        colonist(1, ColonySnapshot.Role.LUMBER),
                        colonist(2, ColonySnapshot.Role.FREE),
                    ),
                    emptyMap(),
                    mapOf(SOURCE to ItemStack(Resource.WOOD, 4)),
                    mapOf(STORAGE to Stockpile.WOOD),
                    emptyMap(),
                )
            world.advanceTicks(1)
            assertEquals(ColonySnapshot.Action.PICK_UP, first(world).job.action)
            assertEquals(JobReason.HELPING, first(world).job.reason)

            world.advanceTicks(4)
            assertEquals(ColonySnapshot.Action.DELIVER, first(world).job.action)
            assertEquals(JobReason.HELPING, first(world).job.reason)
            assertEquals(1, first(world).boldness(MATCHING_INTERESTS_SEED))
            assertEquals(4, first(world).cargo)
            if (blockDelivery) {
                world.schedule(6, SetTerrain(STORAGE.x, STORAGE.y, Terrain.WATER))
                world.advanceTicks(1)
                assertEquals(Job.IDLE, first(world).job)
                assertEquals(4, first(world).cargo)
                assertEquals(0, first(world).boldness(MATCHING_INTERESTS_SEED))
            }

            world.advanceTicks(20)
            val colony = world.snapshot().colony!!
            assertEquals(
                if (blockDelivery) 0 else 2,
                first(world).boldness(MATCHING_INTERESTS_SEED),
            )
            assertEquals(if (blockDelivery) 0 else 4, colony.unitsAt(STORAGE, Resource.WOOD))
            assertEquals(4, colony.piles.values.sumOf(ItemStack::units))
            assertEquals(0, first(world).cargo)
            val outcome: String? = first(world).mind.work!!.outcome
            assertTrue(
                outcome!!.contains(if (blockDelivery) "Perdió la ruta" else "Completó el trabajo")
            )
        }
    }

    companion object {
        private const val MATCHING_INTERESTS_SEED: Long = 3100
        private const val BOLDNESS_TEST_SEED: Long = 80940
        private val START = Cell(2, 2)
        private val TREE = Cell(4, 2)
        private val CROP = Cell(7, 3)
        private val SOURCE = Cell(4, 4)
        private val STORAGE = Cell(9, 4)

        private fun firstChoice(person: Colonist, source: Cell): ColonySnapshot.Action? {
            val world =
                world(
                    listOf(person, colonist(2, ColonySnapshot.Role.FREE)),
                    emptyMap(),
                    mapOf(source to ItemStack(Resource.WOOD, 4)),
                    mapOf(STORAGE to Stockpile.WOOD),
                    readyCrop(),
                )
            world.advanceTicks(1)
            return first(world).job.action
        }

        private fun first(world: WorldState): Colonist {
            return world.snapshot().colony!!.colonists.first()
        }

        private fun colonist(id: Long, role: ColonySnapshot.Role): Colonist {
            return Colonist(id, "Colono " + id, START, role, 0, Job.IDLE)
        }

        private fun readyCrop(): Map<Cell, FoodPlot> {
            return mapOf(CROP to FoodPlot(FoodPlot.Kind.VEGETABLE, 18, 32, 6))
        }

        private fun finishLumberBeforeRest(fatigue: Int, untilTick: Int): Colonist {
            val alba: Colonist = colonist(1, ColonySnapshot.Role.FREE)
            val bruno =
                Colonist(
                    2,
                    "Colono 2",
                    TREE.plus(-1, 0),
                    ColonySnapshot.Role.LUMBER,
                    null,
                    0,
                    Job.IDLE,
                    0,
                    ColonySnapshot.MAX_HEALTH,
                    Job.IDLE,
                    emptyMap(),
                    0,
                    fatigue,
                )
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
            val colony =
                ColonySnapshot(
                    mapOf(TREE to Tree(true, Economy.CHOP_TICKS - 2)),
                    emptyMap(),
                    emptyMap(),
                    emptyMap(),
                    listOf(cabin),
                    listOf(alba, bruno),
                )
            val training: WorldState = world(colony, BOLDNESS_TEST_SEED, 0, 4)
            training.advanceTicks(2)
            assertFalse(training.colony().snapshot().trees.containsKey(TREE))
            training.advanceTicks((untilTick - 2).toLong())
            return training.colony().snapshot().colonists.last()
        }

        private fun world(
            people: List<Colonist>,
            trees: Map<Cell, Tree>,
            piles: Map<Cell, ItemStack>,
            stockpiles: Map<Cell, Stockpile>,
            plots: Map<Cell, FoodPlot>,
            seed: Long = MATCHING_INTERESTS_SEED,
            tick: Long = 0,
            relationships: Map<Direction, Relationship> = emptyMap(),
        ): WorldState {
            val colony =
                ColonySnapshot(
                    trees,
                    emptyMap(),
                    piles,
                    stockpiles,
                    mutableListOf<Building>(),
                    people,
                    plots,
                    if (
                        people.all { p: Colonist ->
                            p.role == ColonySnapshot.Role.LUMBER
                        }
                    )
                        mapOf(
                            ColonySnapshot.Role.LUMBER to 2,
                        )
                    else emptyMap(),
                    relationships = relationships,
                )
            return world(colony, seed, tick, 3)
        }

        private fun world(
            colony: ColonySnapshot,
            seed: Long,
            tick: Long,
            nextId: Long,
        ): WorldState {
            val terrain = MapSnapshot(12, 8, List(96) { Terrain.GRASS })
            return restore(
                WorldSnapshot(
                    "Intenciones",
                    tick,
                    nextId,
                    seed,
                    seed,
                    1,
                    terrain,
                    mutableListOf<ScheduledCommand>(),
                    colony,
                )
            )
        }
    }
}
