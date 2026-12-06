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
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.trade.NeighborInventory
import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradeEmbargo.Response
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.economy.trade.TradePolitics.Reaction
import com.colonystories.simulation.economy.trade.TradeRelations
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
        val world = fixture(existingPost = true, food = 32)
        repeat(2) {
            val arrival = dispatch(world)
            world.advanceTicks(arrival - world.snapshot().tick)
        }
        val valley = offer(world, VALLE_DEL_SAUCE)
        assertTrue(valley.freeRations >= VALLE_DEL_SAUCE.terms.rations + 6)
        assertFalse(valley.neighborInventory.hasWoodFor(VALLE_DEL_SAUCE.terms))
        assertFalse(valley.canVote)
        assertNull(vote(world, 4, reserve = 6))
        assertTrue(offer(world, PASO_DEL_JUNCO).canVote)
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
        verifyContinuation(world, inTransit, VALLE_DEL_SAUCE.terms.travelTicks)
        val overdue = migrateVersion24(world, "v24 con puesto bloqueado")
        assertEquals(NeighborInventory(8, 6), overdue.snapshot().colony!!.tradeRelations.valleyInventory)
        verifyContinuation(world, overdue, 1)

        world.schedule(world.snapshot().tick + 1, SetTerrain(post.x, post.y, Terrain.GRASS))
        world.advanceTicks(1)
        val completed = migrateVersion24(world, "v24 con entrega completada").snapshot().colony!!
        assertTrue(completed.tradePact!!.received)
        assertEquals(world.snapshot().colony!!.tradePolitics, completed.tradePolitics)
        assertEquals(VALLE_DEL_SAUCE.initialInventory, completed.tradeRelations.valleyInventory)
    }

    @Test
    fun anEarlyJuncoTradeAndAnUndispatchedValleyPactDoNotEstablishTheRelationship() {
        val world = fixture(existingPost = true, food = 32)
        val junco = offer(world, PASO_DEL_JUNCO)
        assertEquals(NeighborInventory(12, 0), junco.neighborInventory)
        assertEquals(4, junco.partner.terms.rations)
        assertEquals(6, junco.partner.terms.wood)
        assertTrue(junco.canVote)

        val arrival = dispatch(world, PASO_DEL_JUNCO)
        assertEquals(240L, arrival - world.snapshot().tick)
        assertEquals(NeighborInventory(6, 0), world.colony().snapshot().tradeRelations.juncoInventory)
        assertFalse(offer(world, VALLE_DEL_SAUCE).canVote)
        assertNull(vote(world, 4, reserve = 6))
        world.advanceTicks(arrival - world.snapshot().tick)

        val resumed = roundTrip(world, "Paso del Junco como primer socio")
        val relations = resumed.colony().snapshot().tradeRelations
        assertEquals(VALLE_DEL_SAUCE.initialInventory, relations.valleyInventory)
        assertEquals(NeighborInventory(6, 4), relations.juncoInventory)
        assertFalse(relations.valleyDispatched)
        assertNull(relations.embargo)
        assertTrue(checkNotNull(vote(resumed, 4, reserve = 6)).approved)
        assertFalse(resumed.colony().snapshot().tradeRelations.valleyDispatched)
        assertTrue(useCases.execute(Trade.CANCEL, Trade.Request(resumed, 4)))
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
        val world = fixture(existingPost = true, food = 32)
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
            assertNull(vote(session, 4, reserve = 6))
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
        assertEquals(14, importedWood(world))
        val reopened = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        assertEquals(embargo.copy(outcome = outcome, reopened = true), reopened)
        assertTrue(checkNotNull(vote(world, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        assertEquals(reopened, roundTrip(world, "Nuevo pacto tras la reapertura").colony().snapshot().tradeRelations.embargo)
    }

    @Test
    fun theLongEmbargoLeavesAnImportDependentColonyWithoutItsFirstCabin() {
        val world = fixture(existingPost = true, food = 32)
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
        assertNull(vote(world, 4, reserve = 6))

        verifyContinuation(world, resumed, 1)
        val reopeningShipment = dispatch(world)
        world.advanceTicks(reopeningShipment - world.snapshot().tick)
        advanceUntil(world) { world.colony().buildingAt(cabin)?.complete == true }
    }

    @Test
    fun aBlockedJuncoDeliveryAtReopeningRecordsWaitingAndStillReceivesTheWood() {
        val world = fixture(existingPost = true, food = 32)
        val valleyArrival = dispatch(world)
        world.advanceTicks(valleyArrival - world.snapshot().tick)
        val juncoArrival = dispatch(world, PASO_DEL_JUNCO)
        val embargo = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        world.schedule(juncoArrival, SetTerrain(post.x, post.y, Terrain.WATER))
        world.schedule(embargo.reopensAt, SetTerrain(post.x, post.y, Terrain.GRASS))
        world.advanceTicks(juncoArrival - world.snapshot().tick)
        assertEquals(NeighborInventory(6, 4), world.colony().snapshot().tradeRelations.juncoInventory)
        assertFalse(checkNotNull(world.colony().snapshot().tradePact).received)
        val resumed = roundTrip(world, "Entrega de Paso del Junco demorada")
        verifyContinuation(world, resumed, embargo.reopensAt - world.snapshot().tick - 1)
        assertExpiresAt(world, embargo.reopensAt, null)
        verifyContinuation(world, resumed, 1)
        assertEquals(
            embargo.copy(outcome = TradeEmbargo.Outcome(embargo.reopensAt, Response.WAITED), reopened = true),
            world.colony().snapshot().tradeRelations.embargo,
        )
        assertTrue(checkNotNull(world.colony().snapshot().tradePact).received)
        assertEquals(14, importedWood(world))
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
        assertEquals(world.snapshot(), recovered.snapshot())
        assertEquals(NeighborInventory(8, 6), state.tradeRelations.valleyInventory)
        assertEquals(NeighborInventory(12, 0), state.tradeRelations.juncoInventory)
        assertTrue(state.tradeRelations.valleyDispatched)
        assertTrue(state.tradePolitics.votes.all { it.partner == VALLE_DEL_SAUCE })
        assertTrue(checkNotNull(vote(recovered, 4, reserve = 6, PASO_DEL_JUNCO)).approved)
        assertEquals(recovered.snapshot().tick, recovered.colony().snapshot().tradeRelations.embargo?.startedAt)
    }

    @Test
    fun version26PreservesTheOriginalFiveDayDeadlineWhileActiveAndAfterReopening() {
        val world = fixture(existingPost = true, food = 32)
        val valleyArrival = dispatch(world)
        world.advanceTicks(valleyArrival - world.snapshot().tick)
        dispatch(world, PASO_DEL_JUNCO)
        val current = checkNotNull(world.colony().snapshot().tradeRelations.embargo)
        val originalDeadline = current.startedAt + 600L

        val recovered = migrateLegacyTrade(world, "Embargo v26 en tránsito", 26)
        assertExpiresAt(recovered, originalDeadline, null)
        recovered.advanceTicks(originalDeadline - recovered.snapshot().tick - 1)
        val outcome = checkNotNull(recovered.colony().snapshot().tradeRelations.embargo?.outcome)
        assertEquals(Response.JUNCO_DELIVERY, outcome.response)
        assertExpiresAt(recovered, originalDeadline, outcome)
        recovered.advanceTicks(1)

        val finished = migrateLegacyTrade(recovered, "Embargo v26 reabierto", 26)
        assertEquals(recovered.snapshot(), finished.snapshot())
        assertEquals(current.copy(reopensAt = originalDeadline, outcome = outcome, reopened = true),
            finished.colony().snapshot().tradeRelations.embargo)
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
        useCases.execute(Trade.OFFER, Trade.Request(world, 4, partner))

    private fun assertExpiresAt(world: WorldState, reopensAt: Long, outcome: TradeEmbargo.Outcome?) {
        val embargo = checkNotNull(offer(world, VALLE_DEL_SAUCE).embargo)
        assertEquals(reopensAt, embargo.reopensAt)
        assertEquals(outcome, embargo.outcome)
        assertFalse(offer(world, VALLE_DEL_SAUCE).canVote)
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
    ): WorldState {
        val map = MapSnapshot(18, 12, List(18 * 12) { Terrain.GRASS })
        val buildings = mutableListOf(finished(3, BuildingType.DEPOT, Cell(2, 2)))
        val piles = mutableMapOf(
            firstFood to ItemStack(Resource.FOOD, food / 2),
            secondFood to ItemStack(Resource.FOOD, food - food / 2),
        )
        if (existingPost) buildings.add(finished(4, BuildingType.TRADE_POST, post))
        else piles[Cell(4, 3)] = ItemStack(Resource.WOOD, BuildingType.TRADE_POST.materialUnits)
        if (localWood) piles[Cell(14, 9)] = ItemStack(Resource.WOOD, 1)
        val colony = ColonySnapshot(
            trees = emptyMap(),
            bushes = bushes.associateWith { Bush(marked = false, units = 4) },
            piles = piles,
            stockpiles = emptyMap(),
            buildings = buildings,
            colonists = listOf(
                worker(1, "Alba", firstFood, hunger, role, boldnessAdjustment),
                worker(2, "Bruno", Cell(14, 9), hunger, role, boldnessAdjustment),
            ),
            tradeRelations = TradeRelations(valleyInventory = neighborInventory, valleyDispatched = valleyDispatched),
        )
        return WorldState.restore(WorldSnapshot("Valle del Sauce", 0, 5, 42, 42, 1, map, emptyList(), colony))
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
        assertTrue(checkNotNull(vote(world, 4, reserve = 6, partner)).approved)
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
                if (schema == 26) {
                    sql.execute("ALTER TABLE trade_embargo DROP CONSTRAINT trade_embargo_deadline")
                    sql.execute("ALTER TABLE trade_embargo DROP COLUMN reopens_tick")
                } else {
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

    private fun verifyContinuation(world: WorldState, resumed: WorldState, ticks: Long) {
        world.advanceTicks(ticks)
        resumed.advanceTicks(ticks)
        assertEquals(world.snapshot(), resumed.snapshot())
    }
}
