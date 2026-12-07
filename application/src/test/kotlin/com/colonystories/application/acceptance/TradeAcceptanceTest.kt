package com.colonystories.application.acceptance

import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.trade.NeighborInventory
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeLoad
import com.colonystories.simulation.economy.trade.TradeRoute
import com.colonystories.simulation.economy.trade.TradeConflict.Event.Kind
import com.colonystories.simulation.economy.trade.TradeConflict.Tension
import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradeEmbargo.Response
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.economy.trade.TradePolitics.Reaction
import com.colonystories.simulation.economy.trade.TradeRelations
import com.colonystories.simulation.economy.trade.TradeRestriction
import com.colonystories.simulation.economy.trade.TradeRestriction.Reason.VALLEY_EMBARGO
import com.colonystories.simulation.economy.trade.TradeRestriction.Reason.WITHDRAWAL_AGREEMENT
import com.colonystories.simulation.economy.trade.TradeVoteBlocker
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.construction.Blueprints
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.economy.Trade
import java.nio.file.Path
import java.sql.DriverManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class TradeAcceptanceTest {
    @TempDir
    lateinit var directory: Path

    private val useCases = UseCases().also(Blueprints::register).also(Trade::register)
    private val saves = H2SaveRepository()
    private val post = Cell(11, 4)
    private val firstFood = Cell(3, 3)
    private val secondFood = Cell(5, 4)
    private val gate = Cell(9, 4)
    private val valleyPost = Cell(11, 3)
    private val valleyPostId = 5L
    private val woodStorage = (8..10).map { Cell(7, it) }
    private val day = WorldCalendar.TICKS_PER_DAY.toLong()
    private val escalation = setOf(Kind.PROTEST, Kind.WARNING, Kind.MOBILIZED)

    @Test
    fun shipsDepotRationsAndBuildsWithTheImportedWoodAfterLoading() {
        val world = fixture()
        val postId = useCases.execute(
            Blueprints.PLACE, Blueprints.PlacementRequest(world, BuildingType.TRADE_POST, post, 0),
        )
        val request = Trade.Request(world, postId)
        assertEquals(null, vote(world, postId, reserve = 6))
        advanceUntil(world) { world.colony().buildingAt(post)?.complete == true }

        assertEquals(16, useCases.execute(Trade.OFFER, request).freeRations)
        assertEquals(VALLE_DEL_SAUCE.initialInventory, useCases.execute(Trade.OFFER, request).neighborInventory)
        assertFalse(checkNotNull(vote(world, postId, reserve = 0)).approved)
        assertEquals(null, world.snapshot().colony!!.tradePact)
        assertTrue(checkNotNull(vote(world, postId, reserve = 6)).approved)
        assertEquals(null, vote(world, postId, reserve = 6))
        advanceUntil(world) {
            world.snapshot().colony!!.colonists.any {
                it.job.buildingId == postId && it.job.action == Action.DELIVER
            }
        }
        val loading = roundTrip(world, "carga")
        advanceUntil(world, loading) { world.snapshot().colony!!.tradePact!!.arrivalTick != null }
        val dispatched = world.snapshot()
        val arrival = checkNotNull(dispatched.colony!!.tradePact!!.arrivalTick)
        assertEquals(dispatched.tick + VALLE_DEL_SAUCE.terms.travelTicks, arrival)
        assertEquals(NeighborInventory(8, 0), dispatched.colony!!.tradeRelations.valleyInventory)
        assertEquals(10, dispatched.colony!!.unitsAt(firstFood, Resource.FOOD) +
            dispatched.colony!!.unitsAt(secondFood, Resource.FOOD))
        assertFalse(useCases.execute(Trade.CANCEL, request))
        assertFalse(world.colony().designateDismantling(postId))

        val inTransit = roundTrip(world, "viaje")
        verifyContinuation(world, inTransit, VALLE_DEL_SAUCE.terms.travelTicks - 1)
        assertEquals(0, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))
        assertEquals(NeighborInventory(8, 0), world.snapshot().colony!!.tradeRelations.valleyInventory)
        verifyContinuation(world, inTransit, 1)
        assertTrue(world.snapshot().colony!!.tradePact!!.received)
        assertEquals(VALLE_DEL_SAUCE.terms.wood, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))
        assertEquals(NeighborInventory(8, 6), world.snapshot().colony!!.tradeRelations.valleyInventory)
        advanceUntil(world) { world.snapshot().colony!!.piles.any { (cell, pile) ->
            cell != post && pile.importedWood > 0
        } }
        val received = roundTrip(world, "recibido")

        val cabin = Cell(11, 7)
        for (session in listOf(world, received)) {
            useCases.execute(
                Blueprints.PLACE, Blueprints.PlacementRequest(session, BuildingType.CABIN, cabin, 0),
            )
        }
        advanceUntil(world, received) { world.colony().buildingAt(cabin)?.complete == true }
        assertEquals(0, world.snapshot().colony!!.piles.values
            .filter { it.resource == Resource.WOOD }.sumOf { it.units })
        val reaction = world.snapshot().colony!!.tradePolitics.reactions.single()
        assertEquals(Reaction.Kind.JOY, reaction.kind)
        assertEquals(BuildingType.CABIN, reaction.building)
        val nextVote = checkNotNull(vote(roundTrip(world, "alegría"), postId, reserve = 0))
        val ballot = nextVote.ballots.single { it.colonistId == reaction.colonistId }
        assertEquals(Reaction.Kind.JOY, ballot.memory)
    }

    @Test
    fun approvedShipmentWaitsWhenMealsWouldTakeItBelowTheReserve() {
        val world = fixture(existingPost = true, food = 12, hunger = ColonySnapshot.HUNGER_CRITICAL - 1)
        assertTrue(checkNotNull(vote(world, 4, reserve = 6)).approved)
        world.advanceTicks(90)
        val state = world.snapshot().colony!!
        val pact = checkNotNull(state.tradePact)
        assertEquals(4, pact.stagedRations)
        assertEquals(null, pact.arrivalTick)
        assertEquals(6, useCases.execute(Trade.OFFER, Trade.Request(world, 4)).freeRations)
        assertTrue(state.tradePolitics.reactions.isEmpty())
        roundTrip(world, "reserva")
    }

    @Test
    fun cancelsAPartialLoadAndReturnsFoodWithoutSendingWood() {
        val world = fixture(existingPost = true)
        val request = Trade.Request(world, 4)
        assertTrue(checkNotNull(vote(world, 4, reserve = 6)).approved)
        advanceUntil(world) {
            world.snapshot().colony!!.tradePact!!.stagedRations in 1..<VALLE_DEL_SAUCE.terms.rations
        }
        val staged = world.snapshot().colony!!.tradePact!!.stagedRations
        assertTrue(useCases.execute(Trade.CANCEL, request))
        assertEquals(staged, world.snapshot().colony!!.unitsAt(post, Resource.FOOD))
        assertEquals(null, world.snapshot().colony!!.tradePact)
        assertEquals(VALLE_DEL_SAUCE.initialInventory, world.snapshot().colony!!.tradeRelations.valleyInventory)
        val resumed = roundTrip(world, "cancelado")
        verifyContinuation(world, resumed, VALLE_DEL_SAUCE.terms.travelTicks)
        val state = world.snapshot().colony!!
        assertEquals(16, state.piles.values.filter { it.resource == Resource.FOOD }.sumOf { it.units } +
            state.colonists.filter { it.cargoType == Resource.FOOD }.sumOf { it.cargo })
        assertTrue(state.piles.values.none { it.resource == Resource.WOOD })
        assertEquals(VALLE_DEL_SAUCE.initialInventory, state.tradeRelations.valleyInventory)
    }

    @Test
    fun anOfferReopensAtTheDayChangeWhenTheValleyHasWoodAndRoom() {
        for ((initial, afterProduction) in listOf(
            NeighborInventory(6, 6) to NeighborInventory(8, 4),
            NeighborInventory(8, 8) to NeighborInventory(10, 6),
        )) {
            val world = fixture(existingPost = true, neighborInventory = initial)
            val request = Trade.Request(world, 4)
            val offer = useCases.execute(Trade.OFFER, request)
            assertEquals(initial, offer.neighborInventory)
            assertFalse(offer.canVote)
            assertEquals(null, vote(world, 4, reserve = 6))
            val dayChange = (1L..WorldCalendar.TICKS_PER_DAY).first { WorldCalendar.dayIndex(it) == 1L }

            world.advanceTicks(dayChange - 1)
            assertFalse(useCases.execute(Trade.OFFER, request).canVote)
            assertEquals(initial, world.snapshot().colony!!.tradeRelations.valleyInventory)
            world.advanceTicks(1)
            assertEquals(afterProduction, useCases.execute(Trade.OFFER, request).neighborInventory)
            assertTrue(useCases.execute(Trade.OFFER, request).canVote)
            assertTrue(checkNotNull(vote(world, 4, reserve = 6)).approved)
        }
    }

    @Test
    fun dailyProductionUsesOnlyTheRationsAndStorageAvailable() {
        val dayChange = (1L..WorldCalendar.TICKS_PER_DAY).first { WorldCalendar.dayIndex(it) == 1L }
        for ((initial, afterProduction) in listOf(
            NeighborInventory(6, 1) to NeighborInventory(7, 0),
            NeighborInventory(15, 5) to NeighborInventory(16, 4),
        )) {
            val world = fixture(existingPost = true, neighborInventory = initial)
            world.advanceTicks(dayChange + WorldCalendar.TICKS_PER_DAY)
            assertEquals(afterProduction, world.snapshot().colony!!.tradeRelations.valleyInventory)
        }
    }

    @Test
    fun repeatedShipmentsDepleteTheValleysWoodWhileJuncoCanStillTrade() {
        val world = fixture(existingPost = true, food = 32, multipleRoutes = true)
        repeat(2) {
            val arrival = dispatch(world)
            world.advanceTicks(arrival - world.snapshot().tick)
        }
        val valley = offer(world, VALLE_DEL_SAUCE)
        assertTrue(valley.freeRations >= VALLE_DEL_SAUCE.terms.rations + 6)
        assertFalse(valley.neighborInventory.hasWoodFor(VALLE_DEL_SAUCE.terms))
        assertFalse(valley.canVote)
        assertNull(vote(world, valleyPostId, reserve = 6))
        assertTrue(offer(world, PASO_DEL_JUNCO).canVote)
    }

    @Test
    fun aReducedShipmentSuppliesANewPostWhenTheExistingPartnersWoodIsLow() {
        val initial = NeighborInventory(6, 0)
        val world = fixture(existingPost = true, food = 32, neighborInventory = initial)
        val request = Trade.Request(world, 4, VALLE_DEL_SAUCE)
        assertTrue(useCases.execute(Trade.ASSIGN_ROUTE, request))
        assertEquals(TradeVoteBlocker.NEIGHBOR_WOOD, useCases.execute(Trade.OFFER, request).blocker)

        val newPost = Cell(12, 6)
        useCases.execute(Blueprints.PLACE, Blueprints.PlacementRequest(world, BuildingType.TRADE_POST, newPost, 0))
        val reduced = useCases.execute(Trade.OFFER, request.copy(load = TradeLoad.SMALL))
        assertTrue(reduced.canVote)
        assertFalse(reduced.largeCargoUnlocked)
        assertEquals(VALLE_DEL_SAUCE.terms.copy(rations = 4, wood = 4), reduced.terms)

        val proposal = Trade.Proposal(world, 4, 6, VALLE_DEL_SAUCE, TradeLoad.SMALL)
        assertTrue(checkNotNull(useCases.execute(Trade.VOTE, proposal)).approved)
        advanceUntil(world) { world.colony().snapshot().tradePact?.arrivalTick != null }
        assertEquals(NeighborInventory(2, 0), world.colony().snapshot().tradeRelations.valleyInventory)
        val resumed = roundTrip(world, "Envío reducido en camino")
        advanceUntil(world, resumed) { world.colony().buildingAt(newPost)?.complete == true }
        val pact = checkNotNull(world.colony().snapshot().tradePact)
        assertTrue(pact.received)
        assertEquals(reduced.terms, pact.terms)
        assertEquals(TradeRoute(VALLE_DEL_SAUCE, completedShipments = 1), world.colony().snapshot().tradeRelations.routes[4])
        assertNull(world.colony().snapshot().tradeRelations.routes[world.colony().buildingAt(newPost)?.id])
        advanceTo(world, checkNotNull(pact.arrivalTick) + 2 * day, resumed)
        assertEquals(initial, world.colony().snapshot().tradeRelations.valleyInventory)
    }

    @Test
    fun aReducedShipmentFitsThePartnersWoodAndRationSpace() {
        val smallOffer = { inventory: NeighborInventory ->
            val world = fixture(existingPost = true, neighborInventory = inventory)
            useCases.execute(Trade.OFFER, Trade.Request(world, 4, VALLE_DEL_SAUCE, TradeLoad.SMALL))
        }
        for ((inventory, units) in listOf(NeighborInventory(1, 0) to 1, NeighborInventory(6, 10) to 2)) {
            val offer = smallOffer(inventory)
            assertTrue(offer.canVote)
            assertEquals(VALLE_DEL_SAUCE.terms.copy(rations = units, wood = units), offer.terms)
        }
        assertEquals(TradeVoteBlocker.NEIGHBOR_WOOD, smallOffer(NeighborInventory(0, 0)).blocker)
        assertEquals(TradeVoteBlocker.NEIGHBOR_RATION_SPACE, smallOffer(NeighborInventory(6, 12)).blocker)
    }

    @Test
    fun theWorkerWhoLoadedTheFirstJuncoShipmentReactsAndAsksForMoreReserve() {
        val world = fixture(existingPost = true, food = 32, valleyDispatched = true)
        val arrival = dispatch(world, PASO_DEL_JUNCO)
        val departed = world.snapshot()
        assertEquals(Tension.PROTEST, conflict(world).tension)
        val reaction = checkNotNull(departed.colony).tradePolitics.reactions.single()
        assertEquals(Reaction.Kind.JUNCO_CONCERN, reaction.kind)
        assertEquals(departed.tick, reaction.tick)
        val resumed = roundTrip(world, "Protesta con el envío en camino")
        advanceTo(world, arrival, resumed)

        val request = Trade.Request(world, 4, PASO_DEL_JUNCO)
        val nextVote = checkNotNull(vote(world, 4, reserve = 0, PASO_DEL_JUNCO))
        assertFalse(nextVote.approved)
        val concerned = nextVote.ballots.single { it.colonistId == reaction.colonistId }
        assertEquals(Reaction.Kind.JUNCO_CONCERN, concerned.memory)
        assertEquals(concerned.copy(memory = null).minimumReserve + 2, concerned.minimumReserve)
        assertNull(nextVote.ballots.single { it.colonistId != reaction.colonistId }.memory)
        assertTrue(checkNotNull(vote(world, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        assertTrue(useCases.execute(Trade.CANCEL, request))
        assertEquals(Tension.PROTEST, conflict(world).tension)
        assertEquals(listOf(reaction), world.colony().snapshot().tradePolitics.reactions)
    }

    @Test
    fun aPartlyLoadedJuncoShipmentRemembersItsWorkersAcrossReloading() {
        val world = fixture(
            existingPost = true, food = 32, valleyDispatched = true,
            tradeRoutes = mapOf(4L to TradeRoute(PASO_DEL_JUNCO, completedShipments = 2)),
        )
        val proposal = Trade.Proposal(world, 4, 6, PASO_DEL_JUNCO, TradeLoad.LARGE)
        assertTrue(checkNotNull(useCases.execute(Trade.VOTE, proposal)).approved)
        advanceUntil(world) { world.colony().snapshot().tradePact?.stagedRations in 1..5 }
        val loading = checkNotNull(world.colony().snapshot().tradePact)
        assertNull(loading.arrivalTick)
        assertEquals(1, loading.loadingCrew.size)
        assertTrue(world.colony().snapshot().tradePolitics.reactions.isEmpty())

        val legacy = migrateLegacyTrade(world, "Carga sin historial de la dotación", 29)
        assertEquals(loading.copy(loadingCrew = emptySet()), legacy.colony().snapshot().tradePact)
        assertEquals(world.colony().snapshot().tradeRelations, legacy.colony().snapshot().tradeRelations)

        val resumed = roundTrip(world, "Carga del Junco antes de la protesta")
        advanceUntil(world, resumed) { world.colony().snapshot().tradePact?.arrivalTick != null }
        val departure = world.colony().snapshot()
        assertTrue(checkNotNull(departure.tradePact).loadingCrew.isEmpty())
        val concerned = departure.tradePolitics.reactions.filter { it.kind == Reaction.Kind.JUNCO_CONCERN }
        assertTrue(concerned.map { it.colonistId }.containsAll(loading.loadingCrew))
        assertEquals(concerned.map { it.colonistId }.distinct().size, concerned.size)
    }

    @Test
    fun theValleyOfferDistinguishesAnEmbargoFromLowStockAfterReopening() {
        val world = fixture(
            existingPost = true, food = 32, valleyDispatched = true,
            multipleRoutes = true, neighborInventory = NeighborInventory(4, 0),
        )
        assertTrue(checkNotNull(vote(world, 4, 6, PASO_DEL_JUNCO)).approved)
        assertTrue(useCases.execute(Trade.CANCEL, Trade.Request(world, 4)))
        val deadline = checkNotNull(world.colony().snapshot().tradeRelations.embargo).reopensAt
        val embargoed = offer(world, VALLE_DEL_SAUCE)
        assertEquals(TradeVoteBlocker.RESTRICTION, embargoed.blocker)
        assertEquals(TradeRestriction(VALLEY_EMBARGO, deadline), embargoed.restriction)
        val reduced = Trade.Request(world, valleyPostId, VALLE_DEL_SAUCE, TradeLoad.SMALL)
        assertEquals(TradeVoteBlocker.RESTRICTION, useCases.execute(Trade.OFFER, reduced).blocker)
        assertTrue(offer(world, PASO_DEL_JUNCO).canVote)

        advanceTo(world, deadline)
        val reopened = offer(world, VALLE_DEL_SAUCE)
        assertNull(reopened.restriction)
        assertEquals(TradeVoteBlocker.NEIGHBOR_WOOD, reopened.blocker)
        assertEquals(4, reopened.neighborInventory.wood)
        assertEquals(8, reopened.terms.wood)
        assertTrue(useCases.execute(Trade.OFFER, reduced).canVote)
    }

    @Test
    fun aPostKeepsItsPartnerAndUnlocksLargerShipmentsThroughItsOwnDeliveries() {
        val world = fixture(existingPost = true, food = 32, multipleRoutes = true)
        val junco = Trade.Request(world, 4, PASO_DEL_JUNCO)
        val large = junco.copy(load = TradeLoad.LARGE)
        assertTrue(useCases.execute(Trade.ASSIGN_ROUTE, junco))
        assertTrue(useCases.execute(Trade.ASSIGN_ROUTE, Trade.Request(world, valleyPostId, VALLE_DEL_SAUCE)))
        assertFalse(useCases.execute(Trade.ASSIGN_ROUTE, junco.copy(partner = VALLE_DEL_SAUCE)))
        assertNull(vote(world, 4, reserve = 6, VALLE_DEL_SAUCE))
        assertFalse(useCases.execute(Trade.OFFER, large).canVote)
        assertTrue(checkNotNull(vote(world, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        assertTrue(useCases.execute(Trade.CANCEL, junco))
        assertEquals(TradeRoute(PASO_DEL_JUNCO), world.colony().snapshot().tradeRelations.routes[4])

        val firstArrival = dispatch(world, PASO_DEL_JUNCO)
        val legacy = migrateLegacyTrade(world, "v28 con envío a Paso del Junco", 28)
        assertEquals(world.colony().snapshot().tradePact, legacy.colony().snapshot().tradePact)
        assertEquals(mapOf(4L to TradeRoute(PASO_DEL_JUNCO)), legacy.colony().snapshot().tradeRelations.routes)
        advanceTo(world, firstArrival)
        assertEquals(1L, world.colony().snapshot().tradeRelations.routes.getValue(4).completedShipments)
        assertFalse(useCases.execute(Trade.OFFER, large).largeCargoUnlocked)
        val secondArrival = dispatch(world, PASO_DEL_JUNCO)
        advanceTo(world, secondArrival)
        val resumed = roundTrip(world, "Puesto con dos entregas completadas")
        assertEquals(TradeRoute(VALLE_DEL_SAUCE), resumed.colony().snapshot().tradeRelations.routes[valleyPostId])
        assertTrue(useCases.execute(Trade.OFFER, large.copy(world = resumed)).largeCargoUnlocked)
        assertFalse(useCases.execute(Trade.OFFER, large.copy(world = resumed)).canVote)

        advanceUntil(world, resumed) { useCases.execute(Trade.OFFER, large).canVote }
        for (session in listOf(world, resumed)) {
            val proposal = Trade.Proposal(session, 4, 6, PASO_DEL_JUNCO, TradeLoad.LARGE)
            assertTrue(checkNotNull(useCases.execute(Trade.VOTE, proposal)).approved)
            val terms = checkNotNull(session.colony().snapshot().tradePact).terms
            assertEquals(6, terms.rations)
            assertEquals(8, terms.wood)
            assertEquals(PASO_DEL_JUNCO.terms.travelTicks, terms.travelTicks)
        }
        advanceUntil(world, resumed) { world.colony().snapshot().tradePact?.arrivalTick != null }
    }

    @Test
    fun theValleyReceivesRationsOnceEvenIfTheLocalPostIsBlocked() {
        val world = fixture(existingPost = true)
        val arrival = dispatch(world)
        world.schedule(world.snapshot().tick + 10, SetTerrain(post.x, post.y, Terrain.WATER))
        world.advanceTicks(20)
        assertEquals(Terrain.WATER, world.snapshot().map.terrainAt(post.x, post.y))
        val inTransit = roundTrip(world, "viaje al puesto bloqueado")

        verifyContinuation(world, inTransit, arrival - world.snapshot().tick - 1)
        assertEquals(NeighborInventory(8, 0), world.snapshot().colony!!.tradeRelations.valleyInventory)
        verifyContinuation(world, inTransit, 1)
        assertEquals(NeighborInventory(8, 6), world.snapshot().colony!!.tradeRelations.valleyInventory)
        assertFalse(world.snapshot().colony!!.tradePact!!.received)
        assertEquals(0, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))

        val blocked = roundTrip(inTransit, "madera retenida")
        verifyContinuation(world, blocked, VALLE_DEL_SAUCE.terms.travelTicks)
        assertEquals(NeighborInventory(10, 4), world.snapshot().colony!!.tradeRelations.valleyInventory)
        assertFalse(world.snapshot().colony!!.tradePact!!.received)
        for (session in listOf(world, blocked)) {
            session.schedule(session.snapshot().tick + 1, SetTerrain(post.x, post.y, Terrain.GRASS))
        }
        verifyContinuation(world, blocked, 1)
        assertEquals(VALLE_DEL_SAUCE.terms.wood, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))
        assertTrue(world.snapshot().colony!!.tradePact!!.received)
        assertEquals(NeighborInventory(10, 4), world.snapshot().colony!!.tradeRelations.valleyInventory)
    }

    @Test
    fun version24ReconstructsPendingShipmentsAndKeepsCompletedTradesAsHistory() {
        val world = fixture(existingPost = true)
        val arrival = dispatch(world)
        val inTransit = migrateVersion24(world, "v24 en viaje")
        assertEquals(NeighborInventory(8, 0), inTransit.snapshot().colony!!.tradeRelations.valleyInventory)

        for (session in listOf(world, inTransit)) {
            session.schedule(arrival, SetTerrain(post.x, post.y, Terrain.WATER))
        }
        world.advanceTicks(VALLE_DEL_SAUCE.terms.travelTicks)
        inTransit.advanceTicks(VALLE_DEL_SAUCE.terms.travelTicks)
        assertLegacyTradeState(world, inTransit)
        val overdue = migrateVersion24(world, "v24 con puesto bloqueado")
        assertEquals(NeighborInventory(8, 6), overdue.snapshot().colony!!.tradeRelations.valleyInventory)
        world.advanceTicks(1)
        overdue.advanceTicks(1)
        assertLegacyTradeState(world, overdue)

        world.schedule(world.snapshot().tick + 1, SetTerrain(post.x, post.y, Terrain.GRASS))
        world.advanceTicks(1)
        val completed = migrateVersion24(world, "v24 con entrega completada").snapshot().colony!!
        assertTrue(completed.tradePact!!.received)
        assertEquals(world.snapshot().colony!!.tradePolitics, completed.tradePolitics)
        assertEquals(VALLE_DEL_SAUCE.initialInventory, completed.tradeRelations.valleyInventory)
    }

    @Test
    fun anEarlyJuncoTradeAndAnUndispatchedValleyPactDoNotEstablishTheRelationship() {
        val world = fixture(existingPost = true, food = 32, multipleRoutes = true)
        val junco = offer(world, PASO_DEL_JUNCO)
        assertEquals(NeighborInventory(12, 0), junco.neighborInventory)
        assertEquals(4, junco.partner.terms.rations)
        assertEquals(6, junco.partner.terms.wood)
        assertTrue(junco.canVote)

        val arrival = dispatch(world, PASO_DEL_JUNCO)
        assertEquals(240L, arrival - world.snapshot().tick)
        assertEquals(NeighborInventory(6, 0), world.colony().snapshot().tradeRelations.juncoInventory)
        assertFalse(offer(world, VALLE_DEL_SAUCE).canVote)
        assertNull(vote(world, valleyPostId, reserve = 6))
        world.advanceTicks(arrival - world.snapshot().tick)

        val resumed = roundTrip(world, "Paso del Junco como primer socio")
        val relations = resumed.colony().snapshot().tradeRelations
        assertEquals(VALLE_DEL_SAUCE.initialInventory, relations.valleyInventory)
        assertEquals(NeighborInventory(6, 4), relations.juncoInventory)
        assertFalse(relations.valleyDispatched)
        assertNull(relations.embargo)
        assertTrue(checkNotNull(vote(resumed, valleyPostId, reserve = 6)).approved)
        assertFalse(resumed.colony().snapshot().tradeRelations.valleyDispatched)
        assertTrue(useCases.execute(Trade.CANCEL, Trade.Request(resumed, valleyPostId)))
        assertTrue(checkNotNull(vote(resumed, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        assertNull(resumed.colony().snapshot().tradeRelations.embargo)
    }

    @Test
    fun fearOfTheEmbargoCanTurnTheVoteUntilTheColonyRaisesItsReserve() {
        val withoutRelationship = fixture(existingPost = true, food = 32, boldnessAdjustment = -3)
        val withRelationship = fixture(
            existingPost = true, food = 32, boldnessAdjustment = -3, valleyDispatched = true,
        )

        val safeVote = checkNotNull(vote(withoutRelationship, 4, reserve = 3, PASO_DEL_JUNCO))
        assertTrue(safeVote.approved)
        assertTrue(safeVote.ballots.none { it.fearsEmbargo })
        assertTrue(offer(withRelationship, PASO_DEL_JUNCO).risksEmbargo)
        val cautiousVote = checkNotNull(vote(withRelationship, 4, reserve = 3, PASO_DEL_JUNCO))
        assertFalse(cautiousVote.approved)
        for ((safe, cautious) in safeVote.ballots.zip(cautiousVote.ballots)) {
            assertTrue(cautious.fearsEmbargo)
            assertEquals(safe.minimumReserve + 2, cautious.minimumReserve)
        }
        assertNull(withRelationship.colony().snapshot().tradePact)
        assertNull(withRelationship.colony().snapshot().tradeRelations.embargo)
        assertTrue(offer(withRelationship, VALLE_DEL_SAUCE).canVote)

        val resumed = roundTrip(withRelationship, "Rechazo por temor al embargo")
        assertEquals(cautiousVote, resumed.colony().snapshot().tradePolitics.votes.single())
        assertTrue(checkNotNull(vote(resumed, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        assertFalse(offer(resumed, VALLE_DEL_SAUCE).canVote)
        assertFalse(offer(resumed, PASO_DEL_JUNCO).risksEmbargo)
    }

    @Test
    fun colonistsFinishALocalPlanPlacedBeforeTheEmbargoThroughTheirNormalWork() {
        val world = fixture(existingPost = true, food = 32, valleyDispatched = true, localWood = true)
        val floor = Cell(15, 9)
        world.colony().place(BuildingType.WOOD_FLOOR, floor, 0)
        assertFalse(checkNotNull(world.colony().floorAt(floor)).complete)
        assertTrue(checkNotNull(vote(world, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        val loading = roundTrip(world, "Plano local anterior al embargo")

        advanceUntil(world, loading) { checkNotNull(world.colony().floorAt(floor)).complete }
        val completedAt = world.snapshot().tick
        val outcome = TradeEmbargo.Outcome(completedAt, Response.LOCAL_CONSTRUCTION, BuildingType.WOOD_FLOOR)
        val active = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        assertExpiresAt(world, active.reopensAt, outcome)
        val afterConstruction = roundTrip(world, "Obra local completada")
        verifyContinuation(world, afterConstruction, active.reopensAt - completedAt)
        assertEquals(active.copy(reopened = true), world.colony().snapshot().tradeRelations.embargo)
    }

    @Test
    fun valleyDispatchThenJuncoApprovalStartsTheEmbargoAndDeliversAndReopensOnce() {
        val world = fixture(existingPost = true, food = 32, multipleRoutes = true)
        val valleyArrival = dispatch(world)
        assertTrue(world.colony().snapshot().tradeRelations.valleyDispatched)
        assertFalse(offer(world, PASO_DEL_JUNCO).canVote)
        world.advanceTicks(valleyArrival - world.snapshot().tick)
        val resumed = roundTrip(world, "Antes de votar el envío a Paso del Junco")

        for (session in listOf(world, resumed)) {
            assertTrue(offer(session, PASO_DEL_JUNCO).canVote)
            assertNull(session.colony().snapshot().tradeRelations.embargo)
            assertFalse(checkNotNull(vote(session, 4, reserve = 0, PASO_DEL_JUNCO)).approved)
            assertTrue(offer(session, VALLE_DEL_SAUCE).canVote)
            assertNull(session.colony().snapshot().tradeRelations.embargo)
            assertTrue(checkNotNull(vote(session, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
            assertFalse(offer(session, VALLE_DEL_SAUCE).canVote)
            assertNull(vote(session, valleyPostId, reserve = 6))
        }
        assertEquals(world.snapshot(), resumed.snapshot())
        val state = world.colony().snapshot()
        val pact = checkNotNull(state.tradePact)
        val embargo = checkNotNull(state.tradeRelations.embargo)
        assertEquals(world.snapshot().tick, embargo.startedAt)
        assertEquals(1_200L, embargo.reopensAt - embargo.startedAt)
        assertEquals(PASO_DEL_JUNCO, pact.partner)
        assertEquals(PASO_DEL_JUNCO.terms, pact.terms)
        assertEquals(6, pact.reserve)
        assertEquals(listOf(VALLE_DEL_SAUCE, PASO_DEL_JUNCO, PASO_DEL_JUNCO), state.tradePolitics.votes.map { it.partner })
        assertNull(embargo.outcome)

        advanceUntil(world, resumed) { world.colony().snapshot().tradePact?.arrivalTick != null }
        val arrival = checkNotNull(world.colony().snapshot().tradePact?.arrivalTick)
        assertEquals(PASO_DEL_JUNCO.terms.travelTicks, arrival - world.snapshot().tick)
        val inTransit = roundTrip(world, "Paso del Junco en tránsito durante el embargo")
        verifyContinuation(world, inTransit, arrival - world.snapshot().tick - 1)
        assertExpiresAt(world, embargo.reopensAt, null)
        assertEquals(NeighborInventory(6, 0), world.colony().snapshot().tradeRelations.juncoInventory)
        verifyContinuation(world, inTransit, 1)
        assertEquals(NeighborInventory(6, 4), world.colony().snapshot().tradeRelations.juncoInventory)
        val outcome = TradeEmbargo.Outcome(arrival, Response.JUNCO_DELIVERY)
        assertExpiresAt(world, embargo.reopensAt, outcome)
        assertEquals(14, importedWood(world))

        val afterOutcome = roundTrip(world, "Desenlace registrado con la ruta todavía cerrada")
        verifyContinuation(world, afterOutcome, embargo.reopensAt - world.snapshot().tick - 1)
        assertEquals(NeighborInventory(10, 0), world.colony().snapshot().tradeRelations.juncoInventory)
        assertExpiresAt(world, embargo.reopensAt, outcome)
        verifyContinuation(world, afterOutcome, 1)
        assertTrue(offer(world, VALLE_DEL_SAUCE).canVote)
        assertEquals(14 - ColonySnapshot.REPAIR_WOOD, importedWood(world))
        assertTrue(world.colony().snapshot().colonists.any { it.experienceIn(Role.BUILD) > 0 })
        val reopened = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        assertEquals(embargo.copy(outcome = outcome, reopened = true), reopened)
        assertTrue(checkNotNull(vote(world, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        assertEquals(reopened, roundTrip(world, "Nuevo pacto tras la reapertura").colony().snapshot().tradeRelations.embargo)
    }

    @Test
    fun theLongEmbargoLeavesAnImportDependentColonyWithoutItsFirstCabin() {
        val world = fixture(existingPost = true, food = 32, multipleRoutes = true)
        val firstValleyArrival = dispatch(world)
        world.advanceTicks(firstValleyArrival - world.snapshot().tick)
        val coop = Cell(11, 7)
        val walkway = listOf(Cell(9, 5), Cell(10, 5))
        world.colony().place(BuildingType.COOP, coop, 0)
        for (cell in walkway) world.colony().place(BuildingType.WOOD_FLOOR, cell, 0)
        advanceUntil(world) {
            world.colony().buildingAt(coop)?.complete == true && walkway.all { world.colony().floorAt(it)?.complete == true }
        }
        assertEquals(0, importedWood(world))

        val control = roundTrip(world, "Colonia que depende de la madera del valle")
        val cabin = Cell(7, 7)
        val site = world.colony().place(BuildingType.CABIN, cabin, 0)
        control.colony().place(BuildingType.CABIN, cabin, 0)
        val juncoArrival = dispatch(world, PASO_DEL_JUNCO)
        val valleyArrival = dispatch(control)
        val embargo = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        val outcome = TradeEmbargo.Outcome(juncoArrival, Response.JUNCO_DELIVERY)
        val fifthDay = embargo.startedAt + 5L * WorldCalendar.TICKS_PER_DAY
        assertTrue(juncoArrival < fifthDay && valleyArrival < fifthDay)
        world.advanceTicks(fifthDay - world.snapshot().tick)
        control.advanceTicks(fifthDay - control.snapshot().tick)

        assertTrue(checkNotNull(control.colony().buildingAt(cabin)).complete)
        val stalled = checkNotNull(world.colony().buildingAt(cabin))
        assertFalse(stalled.complete)
        assertEquals(6, stalled.delivered)
        assertEquals("Falta madera", world.colony().siteBlockage(site))
        assertEquals(2L, ReadEconomy.execute(world.snapshot()).woodShortfall())
        assertEquals(0L, ReadEconomy.execute(control.snapshot()).woodShortfall())
        assertExpiresAt(world, embargo.reopensAt, outcome)
        val resumed = roundTrip(world, "Obra paralizada al quinto día")
        verifyContinuation(world, resumed, embargo.reopensAt - fifthDay - 1)
        assertEquals("Falta madera", world.colony().siteBlockage(site))
        assertNull(vote(world, valleyPostId, reserve = 6))

        verifyContinuation(world, resumed, 1)
        val reopeningShipment = dispatch(world)
        world.advanceTicks(reopeningShipment - world.snapshot().tick)
        advanceUntil(world) { world.colony().buildingAt(cabin)?.complete == true }
    }

    @Test
    fun aBlockedJuncoDeliveryAtReopeningRecordsWaitingAndStillReceivesTheWood() {
        val world = fixture(existingPost = true, food = 32, multipleRoutes = true)
        val valleyArrival = dispatch(world)
        world.advanceTicks(valleyArrival - world.snapshot().tick)
        val juncoArrival = dispatch(world, PASO_DEL_JUNCO)
        val embargo = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        world.schedule(juncoArrival, SetTerrain(post.x, post.y, Terrain.WATER))
        world.schedule(embargo.reopensAt, SetTerrain(post.x, post.y, Terrain.GRASS))
        world.advanceTicks(juncoArrival - world.snapshot().tick)
        assertEquals(NeighborInventory(6, 4), world.colony().snapshot().tradeRelations.juncoInventory)
        assertFalse(checkNotNull(world.colony().snapshot().tradePact).received)
        assertEquals(0L, world.colony().snapshot().tradeRelations.routes.getValue(4).completedShipments)
        val resumed = roundTrip(world, "Entrega de Paso del Junco demorada")
        verifyContinuation(world, resumed, embargo.reopensAt - world.snapshot().tick - 1)
        assertExpiresAt(world, embargo.reopensAt, null)
        verifyContinuation(world, resumed, 1)
        assertEquals(
            embargo.copy(outcome = TradeEmbargo.Outcome(embargo.reopensAt, Response.WAITED), reopened = true),
            world.colony().snapshot().tradeRelations.embargo,
        )
        assertTrue(checkNotNull(world.colony().snapshot().tradePact).received)
        assertEquals(1L, world.colony().snapshot().tradeRelations.routes.getValue(4).completedShipments)
        assertEquals(14 - ColonySnapshot.REPAIR_WOOD, importedWood(world))
        assertTrue(world.colony().snapshot().colonists.any { it.experienceIn(Role.BUILD) > 0 })
        assertTrue(offer(world, VALLE_DEL_SAUCE).canVote)
    }

    @Test
    fun anExistingLocalWoodPlanBeatsJuncoDeliveryOnTheSameTick() {
        val arrival = 251L
        val stand = Cell(14, 9)
        for ((type, imported) in listOf(BuildingType.WOOD_FLOOR to 0, BuildingType.WOOD_FLOOR to 1, BuildingType.STONE_FLOOR to 0)) {
            val plan = Building(5, type, stand, 0, false, 1, type.work - 1, ColonySnapshot.FULL_CONDITION, importedWood = imported)
            val builder = Colonist(2, "Bruno", stand, Role.BUILD, 0, Job(Action.WORK, plan.id, null, stand, 0))
            val map = MapSnapshot(18, 12, List(18 * 12) { Terrain.GRASS })
            val colony = ColonySnapshot(
                trees = emptyMap(), bushes = emptyMap(), piles = emptyMap(), stockpiles = emptyMap(),
                buildings = listOf(finished(4, BuildingType.TRADE_POST, post), plan),
                colonists = listOf(worker(1, "Alba", firstFood, 0, Role.HAUL), builder),
                tradePact = TradePact(4, PASO_DEL_JUNCO.terms.rations, arrival, partner = PASO_DEL_JUNCO),
                tradeRelations = TradeRelations(
                    juncoInventory = NeighborInventory(6, 0),
                    valleyDispatched = true,
                    embargo = TradeEmbargo(10),
                    routes = mapOf(4L to TradeRoute(PASO_DEL_JUNCO)),
                ),
            )
            val world = WorldState.restore(WorldSnapshot("Obra y envío", arrival - 1, 6, 42, 42, 1, map, emptyList(), colony))
            val resumed = roundTrip(world, "Obra y envío $type $imported")
            verifyContinuation(world, resumed, 1)

            val state = world.colony().snapshot()
            assertTrue(checkNotNull(world.colony().floorAt(plan.origin)).complete)
            assertTrue(checkNotNull(state.tradePact).received)
            val outcome = if (type == BuildingType.WOOD_FLOOR && imported == 0)
                TradeEmbargo.Outcome(arrival, Response.LOCAL_CONSTRUCTION, type)
            else TradeEmbargo.Outcome(arrival, Response.JUNCO_DELIVERY)
            assertExpiresAt(world, 1_210L, outcome)
        }
    }

    @Test
    fun version25PreservesTheValleyStockAndRemembersADispatchEvenWithoutAPact() {
        val world = fixture(existingPost = true, food = 32)
        val arrival = dispatch(world)
        world.advanceTicks(arrival - world.snapshot().tick)
        assertTrue(checkNotNull(vote(world, 4, reserve = 6)).approved)
        assertTrue(useCases.execute(Trade.CANCEL, Trade.Request(world, 4)))
        assertNull(world.colony().snapshot().tradePact)

        val recovered = migrateLegacyTrade(world, "v25 con despacho anterior", 25)
        val state = recovered.colony().snapshot()
        assertEquals(world.colony().snapshot().tradeRelations.copy(routes = emptyMap()), state.tradeRelations)
        assertEquals(NeighborInventory(8, 6), state.tradeRelations.valleyInventory)
        assertEquals(NeighborInventory(12, 0), state.tradeRelations.juncoInventory)
        assertTrue(state.tradeRelations.valleyDispatched)
        assertTrue(state.tradePolitics.votes.all { it.partner == VALLE_DEL_SAUCE })
        assertTrue(checkNotNull(vote(recovered, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        assertEquals(recovered.snapshot().tick, recovered.colony().snapshot().tradeRelations.embargo?.startedAt)
    }

    @Test
    fun version26PreservesTheOriginalFiveDayDeadlineWhileActiveAndAfterReopening() {
        val world = fixture(existingPost = true, food = 32, multipleRoutes = true)
        val valleyArrival = dispatch(world)
        world.advanceTicks(valleyArrival - world.snapshot().tick)
        dispatch(world, PASO_DEL_JUNCO)
        val current = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        val originalDeadline = current.startedAt + 600L

        val recovered = migrateLegacyTrade(world, "Embargo v26 en tránsito", 26)
        assertEquals(TradeConflict(), conflict(recovered))
        assertExpiresAt(recovered, originalDeadline, null)
        recovered.advanceTicks(originalDeadline - recovered.snapshot().tick - 1)
        val outcome = checkNotNull(recovered.colony().snapshot().tradeRelations.embargo?.outcome)
        assertEquals(Response.JUNCO_DELIVERY, outcome.response)
        assertExpiresAt(recovered, originalDeadline, outcome)
        recovered.advanceTicks(1)

        val finished = migrateLegacyTrade(recovered, "Embargo v26 reabierto", 26)
        assertEquals(TradeConflict(), conflict(finished))
        assertEquals(current.copy(reopensAt = originalDeadline, outcome = outcome, reopened = true),
            finished.colony().snapshot().tradeRelations.embargo)
    }

    @Test
    fun theValleyNegotiatesOnRequestOrFromTheSecondDayAndTheAssemblyCanRejectIt() {
        val world = fixture(existingPost = true, food = 32, valleyDispatched = true, multipleRoutes = true)
        assertTrue(useCases.execute(Trade.ASSIGN_ROUTE, Trade.Request(world, valleyPostId, VALLE_DEL_SAUCE)))
        assertTrue(checkNotNull(vote(world, 4, 6, PASO_DEL_JUNCO)).approved)
        assertTrue(useCases.execute(Trade.CANCEL, Trade.Request(world, 4)))
        val embargo = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        val automatic = roundTrip(world, "Embargo antes de la negociación")
        assertFalse(useCases.execute(Trade.NEGOTIATE, Trade.Request(world, 4)))
        assertTrue(useCases.execute(Trade.NEGOTIATE, Trade.Request(world, valleyPostId)))
        assertTrue(offer(world, VALLE_DEL_SAUCE).embargoRelief)
        assertEquals(Kind.RELIEF_REQUESTED, conflict(world).history.last().kind)
        assertFalse(checkNotNull(vote(world, valleyPostId, 0)).approved)
        assertFalse(offer(world, VALLE_DEL_SAUCE).canVote)
        assertEquals(embargo, world.colony().snapshot().tradeRelations.embargo)
        advanceTo(world, embargo.reopensAt - day)
        assertFalse(offer(world, VALLE_DEL_SAUCE).embargoRelief)
        assertFalse(useCases.execute(Trade.NEGOTIATE, Trade.Request(world, valleyPostId)))

        automatic.advanceTicks(day - 1)
        assertFalse(offer(automatic, VALLE_DEL_SAUCE).embargoRelief)
        automatic.advanceTicks(1)
        assertTrue(offer(automatic, VALLE_DEL_SAUCE).embargoRelief)
        assertEquals(Kind.RELIEF_OFFERED, conflict(automatic).history.last().kind)
        val arrival = dispatch(automatic)
        val shipment = checkNotNull(automatic.colony().snapshot().tradePact)
        assertTrue(shipment.embargoRelief)
        assertEquals(6, shipment.terms.rations)
        assertEquals(8, shipment.terms.wood)
        automatic.schedule(arrival, SetTerrain(valleyPost.x, valleyPost.y, Terrain.WATER))
        val resumed = roundTrip(automatic, "Raciones de reapertura en tránsito")
        advanceTo(automatic, arrival - 1, resumed)
        assertFalse(checkNotNull(automatic.colony().snapshot().tradeRelations.embargo).reopened)
        verifyContinuation(automatic, resumed, 1)
        val reopened = checkNotNull(automatic.colony().snapshot().tradeRelations.embargo)
        assertEquals(arrival, reopened.earlyReopenedAt)
        assertEquals(embargo.reopensAt, reopened.reopensAt)
        assertFalse(checkNotNull(automatic.colony().snapshot().tradePact).received)
        assertEquals(NeighborInventory(8, 6), automatic.colony().snapshot().tradeRelations.valleyInventory)
    }

    @Test
    fun reopeningRetainsTheWarningAndTensionDropsOneStepPerFiveQuietDays() {
        val world = warnedColony()
        val quietDeadline = checkNotNull(conflict(world).coolsAt)
        val legacy = migrateLegacyTrade(world, "Embargo v27 con su plazo original", 27)
        val originalReopening = checkNotNull(world.colony().snapshot().tradeRelations.embargo).reopensAt
        assertEquals(originalReopening, legacy.colony().snapshot().tradeRelations.embargo?.reopensAt)
        assertEquals(TradeConflict(), conflict(legacy))
        advanceTo(legacy, originalReopening - 1)
        assertFalse(checkNotNull(legacy.colony().snapshot().tradeRelations.embargo).reopened)
        legacy.advanceTicks(1)
        assertEquals(originalReopening, legacy.colony().snapshot().tradeRelations.embargo?.actualReopening)

        assertTrue(offer(world, VALLE_DEL_SAUCE).embargoRelief)
        val arrival = dispatch(world)
        advanceTo(world, arrival)
        assertEquals(arrival, world.colony().snapshot().tradeRelations.embargo?.earlyReopenedAt)
        assertEquals(Tension.WARNING, conflict(world).tension)
        advanceTo(world, quietDeadline - 1)
        assertEquals(Tension.WARNING, conflict(world).tension)
        world.advanceTicks(1)
        assertEquals(Tension.PROTEST, conflict(world).tension)
        world.advanceTicks(5 * day)
        assertEquals(Tension.CALM, conflict(world).tension)
        assertEquals(2L, conflict(world).juncoDispatches)
    }

    @Test
    fun dispatchesEscalateAcrossQuietDaysAndAReopenedSave() {
        val world = fixture(existingPost = true, food = 32, fortified = true)
        advanceTo(world, dispatch(world))
        dispatch(world, PASO_DEL_JUNCO)
        advanceTo(world, checkNotNull(conflict(world).coolsAt))
        assertEquals(Tension.CALM, conflict(world).tension)
        assertEquals(1L, conflict(world).juncoDispatches)

        val resumed = migrateLegacyTrade(world, "Antecedentes con el Valle en v30", 30)
        assertLegacyTradeState(world, resumed)
        dispatch(resumed, PASO_DEL_JUNCO)
        assertEquals(Tension.WARNING, conflict(resumed).tension)
        advanceTo(resumed, checkNotNull(conflict(resumed).coolsAt))
        resumed.advanceTicks(5 * day)
        assertEquals(Tension.CALM, conflict(resumed).tension)

        val reloaded = roundTrip(resumed, "Ruta reabierta tras dos despachos al Junco")
        assertTrue(checkNotNull(reloaded.colony().snapshot().tradeRelations.embargo).reopened)
        assertEquals(2L, conflict(reloaded).juncoDispatches)
        dispatch(reloaded, PASO_DEL_JUNCO)
        assertEquals(Tension.MOBILIZED, conflict(reloaded).tension)
        assertEquals(listOf(Kind.PROTEST, Kind.WARNING, Kind.MOBILIZED), conflict(reloaded).history.map { it.kind }.filter { it in escalation })
    }

    @Test
    fun aClosedGateABargainAndAnUndefendedPostResolveTheSameRaidDifferently() {
        val world = warnedColony()
        advanceUntil(world) { offer(world, PASO_DEL_JUNCO).canVote }
        assertFalse(checkNotNull(vote(world, 4, 0, PASO_DEL_JUNCO)).approved)
        assertTrue(checkNotNull(vote(world, 4, 6, PASO_DEL_JUNCO)).approved)
        assertTrue(useCases.execute(Trade.CANCEL, Trade.Request(world, 4)))
        assertEquals(Tension.WARNING, conflict(world).tension)
        assertEquals(listOf(Kind.PROTEST, Kind.WARNING), conflict(world).history.map { it.kind }.filter { it in escalation })

        val warningSave = roundTrip(world, "Advertencia antes del tercer despacho")
        val arrival = dispatch(world, PASO_DEL_JUNCO)
        assertEquals(arrival, dispatch(warningSave, PASO_DEL_JUNCO))
        assertEquals(world.snapshot(), warningSave.snapshot())
        val raid = checkNotNull(conflict(world).raid)
        assertEquals(4L, raid.postId)
        assertEquals(Tension.MOBILIZED, conflict(world).tension)
        assertEquals(listOf(Kind.PROTEST, Kind.WARNING, Kind.MOBILIZED), conflict(world).history.map { it.kind }.filter { it in escalation })
        val blocked = roundTrip(world, "Movilización con una puerta para cerrar")
        val dismantling = roundTrip(world, "Movilización con un puesto para desmontar")
        assertTrue(useCases.execute(Trade.SUSPEND_JUNCO, Trade.Request(warningSave, 4)))
        assertNull(conflict(warningSave).raid)
        assertEquals(arrival, warningSave.colony().snapshot().tradePact?.arrivalTick)
        val gateId = checkNotNull(blocked.colony().buildingAt(gate)).id
        assertTrue(useCases.execute(Blueprints.SET_DOOR_OPEN, Blueprints.DoorRequest(blocked, gateId, false)))
        for (cell in woodStorage) assertTrue(blocked.colony().removeStockpile(cell))
        val repairStock = world.colony().snapshot().piles.filterValues { it.resource == Resource.WOOD }.keys
        assertTrue(repairStock.isNotEmpty() && post !in repairStock)
        for (cell in repairStock) {
            world.schedule(world.snapshot().tick + 1, SetTerrain(cell.x, cell.y, Terrain.WATER))
        }

        advanceTo(world, raid.entersAt - 1)
        assertTrue(checkNotNull(conflict(world).raid).soldiers.isEmpty())
        world.advanceTicks(1)
        val entrants = checkNotNull(conflict(world).raid).soldiers
        assertEquals(2, entrants.map { it.id }.distinct().size)
        assertEquals(2, entrants.map { it.position }.distinct().size)
        assertTrue(entrants.all { it.position.y == 0 || it.position.x == 17 })
        world.advanceTicks(1)
        assertTrue(checkNotNull(conflict(world).raid).soldiers.all { !it.route.isNullOrEmpty() })
        val fromVersion31 = migrateLegacyTrade(world, "Incursión en v31", 31)
        assertLegacyTradeState(world, fromVersion31)
        val marchSave = roundTrip(world, "Soldados con rutas en marcha")
        advanceUntil(world, marchSave) { checkNotNull(conflict(world).raid).soldiers.all { it.attacking } }
        val marchFile = directory.resolve("Soldados con rutas en marcha.mv.db")
        saves.save(marchFile, world.snapshot())
        assertEquals(world.snapshot(), saves.load(marchFile))
        val soldiers = checkNotNull(conflict(world).raid).soldiers
        val hitTick = soldiers.minOf { checkNotNull(it.nextStrikeAt) }
        val attackSave = roundTrip(world, "Soldados a punto de golpear el puesto")
        val agreement = roundTrip(world, "Incursión para pactar la retirada")
        assertTrue(useCases.execute(Trade.SUSPEND_JUNCO, Trade.Request(agreement, 4)))
        val deadline = checkNotNull(conflict(agreement).juncoSuspendedUntil)
        assertEquals(5 * day, deadline - agreement.snapshot().tick)
        assertEquals(Tension.CALM, conflict(agreement).tension)
        assertEquals(3L, conflict(agreement).juncoDispatches)
        assertNull(conflict(agreement).raid)
        assertEquals(world.colony().snapshot().tradeRelations.embargo, agreement.colony().snapshot().tradeRelations.embargo)
        val suspensionSave = roundTrip(agreement, "Cinco días sin despachos al Junco")
        advanceTo(agreement, arrival, suspensionSave)
        assertTrue(checkNotNull(agreement.colony().snapshot().tradePact).received)
        assertTrue(checkNotNull(agreement.colony().buildingAt(post)).condition > 0)
        advanceTo(agreement, deadline - 1, suspensionSave)
        assertFalse(offer(agreement, PASO_DEL_JUNCO).canVote)
        assertEquals(TradeVoteBlocker.RESTRICTION, offer(agreement, PASO_DEL_JUNCO).blocker)
        assertEquals(TradeRestriction(WITHDRAWAL_AGREEMENT, deadline), offer(agreement, PASO_DEL_JUNCO).restriction)
        verifyContinuation(agreement, suspensionSave, 1)
        assertNull(conflict(agreement).juncoSuspendedUntil)
        assertNull(offer(agreement, PASO_DEL_JUNCO).restriction)
        assertEquals(3L, conflict(agreement).juncoDispatches)

        advanceTo(world, hitTick - 1, attackSave)
        repeat(13) {
            val colony = world.colony().snapshot()
            val condition = colony.buildings.first { it.origin == post }.condition
            val wear = colony.colonists.count { it.position == post }
            val hits = checkNotNull(conflict(world).raid).soldiers.count { it.nextStrikeAt == world.snapshot().tick + 1 }
            verifyContinuation(world, attackSave, 1)
            assertEquals(condition - wear - 500 * hits, checkNotNull(world.colony().buildingAt(post)).condition)
        }
        advanceUntil(world, attackSave) { checkNotNull(world.colony().buildingAt(post)).condition == 0 }
        assertNull(conflict(world).raid)
        assertEquals(Kind.POST_DISABLED, conflict(world).history.last().kind)
        assertEquals(Tension.PROTEST, conflict(world).tension)
        saves.save(marchFile, world.snapshot())
        assertEquals(world.snapshot(), saves.load(marchFile))
        advanceTo(world, arrival, attackSave)
        assertEquals(4, world.colony().snapshot().tradeRelations.juncoInventory.rations)
        assertFalse(checkNotNull(world.colony().snapshot().tradePact).received)
        assertTrue(offer(world, PASO_DEL_JUNCO).postDisabled)
        for (session in listOf(world, attackSave)) {
            for (cell in repairStock) session.schedule(session.snapshot().tick + 1, SetTerrain(cell.x, cell.y, Terrain.GRASS))
            assertTrue(session.colony().assign(2, Role.BUILD))
        }
        advanceUntil(world, attackSave) { checkNotNull(world.colony().snapshot().tradePact).received }
        assertEquals(ColonySnapshot.FULL_CONDITION, checkNotNull(world.colony().buildingAt(post)).condition)

        advanceUntil(world) { offer(world, PASO_DEL_JUNCO).canVote }
        dispatch(world, PASO_DEL_JUNCO)
        assertEquals(4L, conflict(world).juncoDispatches)
        assertEquals(Tension.MOBILIZED, conflict(world).tension)
        val strongerRaid = roundTrip(world, "Incursión agravada por los antecedentes")
        advanceUntil(world, strongerRaid) { checkNotNull(conflict(world).raid).soldiers.any { it.attacking } }
        val strongerHit = checkNotNull(conflict(world).raid).soldiers.mapNotNull { it.nextStrikeAt }.min()
        advanceTo(world, strongerHit - 1, strongerRaid)
        val beforeHit = checkNotNull(world.colony().buildingAt(post)).condition
        val wear = world.colony().snapshot().colonists.count { it.position == post }
        val hits = checkNotNull(conflict(world).raid).soldiers.count { it.nextStrikeAt == strongerHit }
        verifyContinuation(world, strongerRaid, 1)
        assertEquals(beforeHit - wear - 600 * hits, checkNotNull(world.colony().buildingAt(post)).condition)

        advanceTo(blocked, raid.entersAt + 10)
        assertTrue(checkNotNull(conflict(blocked).raid).blocked)
        val rerouted = roundTrip(blocked, "Soldados esperando ante una puerta cerrada")
        assertTrue(useCases.execute(Blueprints.SET_DOOR_OPEN, Blueprints.DoorRequest(rerouted, gateId, true)))
        rerouted.advanceTicks(1)
        assertTrue(checkNotNull(conflict(rerouted).raid).soldiers.any { !it.route.isNullOrEmpty() })
        advanceUntil(rerouted) { checkNotNull(conflict(rerouted).raid).soldiers.any { it.attacking } }
        advanceTo(blocked, raid.entersAt + 2 * day - 1)
        assertTrue(checkNotNull(conflict(blocked).raid).blocked)
        assertTrue(checkNotNull(blocked.colony().buildingAt(post)).condition > 0)
        blocked.advanceTicks(1)
        assertNull(conflict(blocked).raid)
        assertEquals(Kind.ACCESS_BLOCKED, conflict(blocked).history.last().kind)

        assertTrue(dismantling.colony().assign(2, Role.BUILD))
        assertTrue(useCases.execute(Blueprints.SET_DISMANTLING, Blueprints.DismantlingRequest(dismantling, 4, true)))
        advanceUntil(dismantling) { dismantling.colony().buildingAt(post) == null }
        assertEquals(Kind.POST_REMOVED, conflict(dismantling).history.last().kind)
        assertFalse(dismantling.colony().snapshot().tradeRelations.routes.containsKey(4))
        val removedSave = roundTrip(dismantling, "Despacho en tránsito con el puesto desmontado")
        advanceTo(dismantling, arrival, removedSave)
        assertEquals(4, dismantling.colony().snapshot().tradeRelations.juncoInventory.rations)
        assertTrue(checkNotNull(dismantling.colony().snapshot().tradePact).received)
    }

    @Test
    fun aWithdrawalAgreementReturnsAStagedLoadWhileKeepingTheEmbargoDeadline() {
        val world = warnedColony()
        advanceUntil(world) { offer(world, PASO_DEL_JUNCO).canVote }
        val quiet = roundTrip(world, "Advertencia para evitar la movilización")
        assertTrue(offer(quiet, PASO_DEL_JUNCO).canVote)
        assertTrue(useCases.execute(Trade.SUSPEND_JUNCO, Trade.Request(quiet, 4)))
        assertFalse(offer(quiet, PASO_DEL_JUNCO).canVote)
        assertTrue(checkNotNull(vote(world, 4, 6, PASO_DEL_JUNCO)).approved)
        advanceUntil(world) {
            val colony = world.colony().snapshot()
            colony.colonists.any {
                it.job.buildingId == 4L && it.job.action == Action.DELIVER &&
                    colony.piles[it.position]?.resource != Resource.FOOD
            }
        }
        val nextTick = world.snapshot().tick + 1
        for ((cell, pile) in world.colony().snapshot().piles) {
            if (pile.resource == Resource.FOOD) world.schedule(nextTick, SetTerrain(cell.x, cell.y, Terrain.WATER))
        }
        advanceUntil(world) { checkNotNull(world.colony().snapshot().tradePact).stagedRations > 0 }
        val before = world.colony().snapshot()
        val pending = checkNotNull(before.tradePact)
        assertNull(pending.arrivalTick)
        assertEquals(Tension.WARNING, conflict(world).tension)
        val cancelled = roundTrip(world, "Cargamento detenido a la espera de respetar la reserva")
        assertTrue(useCases.execute(Trade.CANCEL, Trade.Request(cancelled, 4)))
        assertEquals(Tension.WARNING, conflict(cancelled).tension)
        assertNull(cancelled.colony().snapshot().tradePact)
        assertTrue(useCases.execute(Trade.SUSPEND_JUNCO, Trade.Request(world, 4)))
        val after = world.colony().snapshot()
        assertNull(after.tradePact)
        assertNull(conflict(world).raid)
        assertEquals(before.tradeRelations.embargo, after.tradeRelations.embargo)
        assertEquals(before.tradeRelations.juncoInventory, after.tradeRelations.juncoInventory)
        assertEquals(foodOnHand(before) + pending.stagedRations, foodOnHand(after))
    }

    private fun foodOnHand(colony: ColonySnapshot): Int =
        colony.piles.values.filter { it.resource == Resource.FOOD }.sumOf { it.units } +
            colony.colonists.filter { it.cargoType == Resource.FOOD }.sumOf { it.cargo } +
            colony.pendingReturns.filter { it.material == Resource.FOOD }.sumOf { it.units }

    private fun warnedColony(): WorldState {
        val world = fixture(existingPost = true, food = 32, fortified = true)
        advanceTo(world, dispatch(world))
        val firstArrival = dispatch(world, PASO_DEL_JUNCO)
        assertEquals(Tension.PROTEST, conflict(world).tension)
        advanceTo(world, firstArrival)
        val secondArrival = dispatch(world, PASO_DEL_JUNCO)
        assertEquals(Tension.WARNING, conflict(world).tension)
        assertNull(conflict(world).raid)
        advanceTo(world, secondArrival)
        return world
    }

    private fun conflict(world: WorldState) = world.colony().snapshot().tradeRelations.conflict

    private fun advanceTo(world: WorldState, tick: Long, resumed: WorldState? = null) {
        val ticks = tick - world.snapshot().tick
        if (resumed == null) world.advanceTicks(ticks) else verifyContinuation(world, resumed, ticks)
    }

    @Test
    fun colonistWhoMissedAMealRemembersItInTheNextVote() {
        val bushes = listOf(Cell(17, 11), Cell(17, 10), Cell(16, 11))
        val world = fixture(existingPost = true, food = 7, hunger = 300, role = Role.BUILD, bushes = bushes)
        for (cell in bushes) world.schedule(1, SetTerrain(cell.x, cell.y, Terrain.WATER))
        val firstVote = checkNotNull(vote(world, 4, reserve = 1))
        assertTrue(firstVote.approved)
        advanceUntil(world) {
            world.snapshot().colony!!.tradePolitics.reactions.any { it.kind == Reaction.Kind.ANGER }
        }
        val reloaded = roundTrip(world, "enojo")
        val angry = checkNotNull(reloaded.snapshot().colony!!.tradePolitics.reactions
            .firstOrNull { it.kind == Reaction.Kind.ANGER })
        val reopenTick = reloaded.snapshot().tick + 1
        for (cell in bushes) {
            reloaded.schedule(reopenTick, SetTerrain(cell.x, cell.y, Terrain.GRASS))
            assertTrue(reloaded.colony().markBush(cell, true))
        }
        advanceUntil(reloaded) { useCases.execute(Trade.OFFER, Trade.Request(reloaded, 4)).canVote }
        val nextVote = checkNotNull(vote(reloaded, 4, reserve = 0))
        val ballot = nextVote.ballots.single { it.colonistId == angry.colonistId }
        assertEquals(Reaction.Kind.ANGER, ballot.memory)
        assertTrue(ballot.minimumReserve >= 2)
        assertFalse(nextVote.approved)
    }

    private fun vote(world: WorldState, postId: Long, reserve: Int, partner: TradePartner = VALLE_DEL_SAUCE) =
        useCases.execute(Trade.VOTE, Trade.Proposal(world, postId, reserve, partner))

    private fun offer(world: WorldState, partner: TradePartner) =
        useCases.execute(Trade.OFFER, Trade.Request(world, routePost(world, partner), partner))

    private fun routePost(world: WorldState, partner: TradePartner): Long {
        val dedicatedPost = world.colony().buildingAt(valleyPost)
        return if (partner == VALLE_DEL_SAUCE && dedicatedPost?.id == valleyPostId) valleyPostId else 4
    }

    private fun assertExpiresAt(world: WorldState, reopensAt: Long, outcome: TradeEmbargo.Outcome?) {
        val embargo = checkNotNull(offer(world, VALLE_DEL_SAUCE).embargo)
        assertEquals(reopensAt, embargo.reopensAt)
        assertEquals(outcome, embargo.outcome)
        val offer = offer(world, VALLE_DEL_SAUCE)
        assertTrue(!offer.canVote || offer.embargoRelief)
    }

    private fun importedWood(world: WorldState): Int {
        val state = world.colony().snapshot()
        return state.piles.values.sumOf { it.importedWood } + state.colonists.sumOf { it.importedWood }
    }

    private fun fixture(
        existingPost: Boolean = false,
        food: Int = 16,
        hunger: Int = 0,
        role: Role = Role.HAUL,
        bushes: List<Cell> = emptyList(),
        neighborInventory: NeighborInventory = VALLE_DEL_SAUCE.initialInventory,
        valleyDispatched: Boolean = false,
        boldnessAdjustment: Int = 0,
        localWood: Boolean = false,
        fortified: Boolean = false,
        multipleRoutes: Boolean = false,
        tradeRoutes: Map<Long, TradeRoute> = emptyMap(),
    ): WorldState {
        val map = MapSnapshot(18, 12, List(18 * 12) { Terrain.GRASS })
        val buildings = mutableListOf(finished(3, BuildingType.DEPOT, Cell(2, 2)))
        val piles = mutableMapOf(
            firstFood to ItemStack(Resource.FOOD, food / 2),
            secondFood to ItemStack(Resource.FOOD, food - food / 2),
        )
        if (existingPost) {
            val site = finished(4, BuildingType.TRADE_POST, post)
            buildings.add(if (fortified) site.wear(1_000) else site)
        }
        else piles[Cell(4, 3)] = ItemStack(Resource.WOOD, BuildingType.TRADE_POST.materialUnits)
        if (fortified || multipleRoutes) buildings.add(finished(valleyPostId, BuildingType.TRADE_POST, valleyPost))
        if (localWood) piles[Cell(14, 9)] = ItemStack(Resource.WOOD, 1)
        val doors = mutableMapOf(3L to ColonySnapshot.DoorState.CLOSED)
        if (fortified) {
            piles[Cell(3, 4)] = ItemStack(Resource.FOOD, 16)
            piles[Cell(4, 4)] = ItemStack(Resource.FOOD, 16)
            for (y in 2..6) {
                for (x in 9..13) {
                    if (y in 3..5 && x in 10..12) continue
                    val cell = Cell(x, y)
                    val id = buildings.last().id + 1
                    val type = if (cell == gate) BuildingType.DOOR else BuildingType.WALL
                    buildings.add(finished(id, type, cell))
                    if (cell == gate) doors[id] = ColonySnapshot.DoorState.HELD_OPEN
                }
            }
        }
        val colony = ColonySnapshot(
            trees = emptyMap(),
            bushes = bushes.associateWith { Bush(marked = false, units = 4) },
            piles = piles,
            stockpiles = if (fortified) woodStorage.associateWith { Stockpile.WOOD } else emptyMap(),
            buildings = buildings,
            doors = doors,
            colonists = listOf(
                worker(1, "Alba", firstFood, hunger, role, boldnessAdjustment),
                worker(2, "Bruno", Cell(14, 9), hunger, role, boldnessAdjustment),
            ),
            tradeRelations = TradeRelations(valleyInventory = neighborInventory, valleyDispatched = valleyDispatched, routes = tradeRoutes),
        )
        return WorldState.restore(
            WorldSnapshot("Valle del Sauce", 0, maxOf(5L, buildings.last().id + 1), 42, 42, 1, map, emptyList(), colony),
        )
    }

    private fun finished(id: Long, type: BuildingType, cell: Cell): Building =
        Building(id, type, cell, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)

    private fun worker(id: Long, name: String, cell: Cell, hunger: Int, role: Role, boldnessAdjustment: Int = 0): Colonist =
        Colonist(
            id, name, cell, role, null, 0, Job.IDLE, hunger, ColonySnapshot.MAX_HEALTH, Job.IDLE,
            boldnessAdjustment = boldnessAdjustment,
        )

    private fun roundTrip(world: WorldState, name: String): WorldState {
        val file = directory.resolve("$name.mv.db")
        saves.save(file, world.snapshot())
        val loaded = saves.load(file)
        assertEquals(world.snapshot(), loaded)
        return WorldState.restore(loaded)
    }

    private fun dispatch(world: WorldState, partner: TradePartner = VALLE_DEL_SAUCE): Long {
        assertTrue(checkNotNull(vote(world, routePost(world, partner), reserve = 6, partner)).approved)
        advanceUntil(world) { world.snapshot().colony!!.tradePact!!.arrivalTick != null }
        return checkNotNull(world.snapshot().colony!!.tradePact!!.arrivalTick)
    }

    private fun migrateVersion24(world: WorldState, name: String): WorldState = migrateLegacyTrade(world, name, 24)

    private fun migrateLegacyTrade(world: WorldState, name: String, schema: Int): WorldState {
        val base = directory.resolve(name)
        val file = directory.resolve("$name.mv.db")
        saves.save(file, world.snapshot())
        DriverManager.getConnection("jdbc:h2:file:$base", "sa", "").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("DROP TABLE lifetime_experience, personal_events, deceased")
                sql.execute("DROP TABLE person_ids CASCADE")
                sql.execute("ALTER TABLE work_assignments DROP COLUMN infant_id")
                sql.execute("DELETE FROM catalog_buildings WHERE id = 'CEMETERY'")
                sql.execute("DROP TABLE raid_proximity_damage")
                sql.execute("DROP TABLE army_recruits, resident_dates, households, settlement_population, colony_milestones")
                sql.execute("ALTER TABLE colonists DROP COLUMN gender_name")
                sql.execute("DELETE FROM catalog_buildings WHERE id IN ('FAMILY_HOME', 'SCHOOL')")
                sql.execute("DELETE FROM catalog_professions WHERE id = 'TEACH'")
                if (schema >= 28) sql.execute("ALTER TABLE raid_soldiers DROP COLUMN interceptions")
                if (schema < 30) sql.execute("DROP TABLE trade_loaders")
                if (schema in 28..30) sql.execute("ALTER TABLE trade_conflict DROP COLUMN junco_dispatches")
                if (schema < 29) sql.execute("DROP TABLE trade_routes")
                if (schema < 28) {
                    sql.execute("DROP TABLE raid_route, raid_soldiers, trade_conflict_history, trade_conflict")
                    sql.execute("ALTER TABLE trade_pact DROP COLUMN (embargo_relief, removed_post_cell)")
                    sql.execute("ALTER TABLE trade_embargo DROP COLUMN early_reopened_tick")
                }
                if (schema == 26) {
                    sql.execute("ALTER TABLE trade_embargo DROP CONSTRAINT trade_embargo_deadline")
                    sql.execute("ALTER TABLE trade_embargo DROP COLUMN reopens_tick")
                } else if (schema < 26) {
                    sql.execute("DROP TABLE trade_embargo")
                    sql.execute("ALTER TABLE trade_pact DROP COLUMN (partner, agreed_rations, agreed_wood, travel_ticks)")
                    sql.execute("ALTER TABLE trade_votes DROP COLUMN partner")
                    sql.execute("ALTER TABLE trade_ballots DROP COLUMN fears_embargo")
                    if (schema == 24) {
                        sql.execute("DROP TABLE trade_neighbor_inventory")
                    } else {
                        sql.execute("ALTER TABLE trade_neighbor_inventory DROP COLUMN (junco_wood, junco_rations, valley_dispatched)")
                    }
                }
                sql.executeUpdate("UPDATE world_metadata SET schema_version = $schema")
            }
        }
        assertTrue(saves.colonies(directory).any { it.file == file })
        val legacy = saves.openForEditing(file).use { edit ->
            val loaded = edit.load()
            edit.save(loaded)
            loaded
        }
        val migrated = saves.load(file)
        assertEquals(legacy, migrated)
        return WorldState.restore(migrated)
    }

    private fun advanceUntil(world: WorldState, resumed: WorldState? = null, condition: () -> Boolean) {
        repeat(300) {
            if (condition()) return
            world.advanceTicks(1)
            if (resumed != null) {
                resumed.advanceTicks(1)
                assertEquals(world.snapshot(), resumed.snapshot())
            }
        }
        assertTrue(condition(), "La colonia no completó el paso esperado")
    }

    private fun assertLegacyTradeState(original: WorldState, migrated: WorldState) {
        // Saves before v32 reconstruct missing birthdays relative to the date of migration.
        val expected = original.colony().snapshot()
        val actual = migrated.colony().snapshot()
        assertEquals(original.snapshot().tick, migrated.snapshot().tick)
        assertEquals(expected.colonists, actual.colonists)
        assertEquals(expected.buildings, actual.buildings)
        assertEquals(expected.piles, actual.piles)
        assertEquals(expected.tradePact, actual.tradePact)
        assertEquals(expected.tradeRelations, actual.tradeRelations)
        assertEquals(expected.tradePolitics, actual.tradePolitics)
        assertEquals(expected.chronicle, actual.chronicle)
    }

    private fun verifyContinuation(world: WorldState, resumed: WorldState, ticks: Long) {
        world.advanceTicks(ticks)
        resumed.advanceTicks(ticks)
        assertEquals(world.snapshot(), resumed.snapshot())
    }
}
