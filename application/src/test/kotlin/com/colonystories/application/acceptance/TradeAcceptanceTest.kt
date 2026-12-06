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
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePolitics.Reaction
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.construction.Blueprints
import com.colonystories.usecases.economy.Trade
import java.nio.file.Path
import java.sql.DriverManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
        assertEquals(NeighborInventory.INITIAL, useCases.execute(Trade.OFFER, request).neighborInventory)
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
        assertEquals(dispatched.tick + TradePact.TRAVEL_TICKS, arrival)
        assertEquals(NeighborInventory(8, 0), dispatched.colony!!.neighborInventory)
        assertEquals(10, dispatched.colony!!.unitsAt(firstFood, Resource.FOOD) +
            dispatched.colony!!.unitsAt(secondFood, Resource.FOOD))
        assertFalse(useCases.execute(Trade.CANCEL, request))
        assertFalse(world.colony().designateDismantling(postId))

        val inTransit = roundTrip(world, "viaje")
        verifyContinuation(world, inTransit, TradePact.TRAVEL_TICKS - 1)
        assertEquals(0, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))
        assertEquals(NeighborInventory(8, 0), world.snapshot().colony!!.neighborInventory)
        verifyContinuation(world, inTransit, 1)
        assertTrue(world.snapshot().colony!!.tradePact!!.received)
        assertEquals(TradePact.WOOD, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))
        assertEquals(NeighborInventory(8, 6), world.snapshot().colony!!.neighborInventory)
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
            world.snapshot().colony!!.tradePact!!.stagedRations in 1..<TradePact.RATIONS
        }
        val staged = world.snapshot().colony!!.tradePact!!.stagedRations
        assertTrue(useCases.execute(Trade.CANCEL, request))
        assertEquals(staged, world.snapshot().colony!!.unitsAt(post, Resource.FOOD))
        assertEquals(null, world.snapshot().colony!!.tradePact)
        assertEquals(NeighborInventory.INITIAL, world.snapshot().colony!!.neighborInventory)
        val resumed = roundTrip(world, "cancelado")
        verifyContinuation(world, resumed, TradePact.TRAVEL_TICKS)
        val state = world.snapshot().colony!!
        assertEquals(16, state.piles.values.filter { it.resource == Resource.FOOD }.sumOf { it.units } +
            state.colonists.filter { it.cargoType == Resource.FOOD }.sumOf { it.cargo })
        assertTrue(state.piles.values.none { it.resource == Resource.WOOD })
        assertEquals(NeighborInventory.INITIAL, state.neighborInventory)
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
            assertEquals(initial, world.snapshot().colony!!.neighborInventory)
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
            assertEquals(afterProduction, world.snapshot().colony!!.neighborInventory)
        }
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
        assertEquals(NeighborInventory(8, 0), world.snapshot().colony!!.neighborInventory)
        verifyContinuation(world, inTransit, 1)
        assertEquals(NeighborInventory(8, 6), world.snapshot().colony!!.neighborInventory)
        assertFalse(world.snapshot().colony!!.tradePact!!.received)
        assertEquals(0, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))

        val blocked = roundTrip(inTransit, "madera retenida")
        verifyContinuation(world, blocked, TradePact.TRAVEL_TICKS)
        assertEquals(NeighborInventory(10, 4), world.snapshot().colony!!.neighborInventory)
        assertFalse(world.snapshot().colony!!.tradePact!!.received)
        for (session in listOf(world, blocked)) {
            session.schedule(session.snapshot().tick + 1, SetTerrain(post.x, post.y, Terrain.GRASS))
        }
        verifyContinuation(world, blocked, 1)
        assertEquals(TradePact.WOOD, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))
        assertTrue(world.snapshot().colony!!.tradePact!!.received)
        assertEquals(NeighborInventory(10, 4), world.snapshot().colony!!.neighborInventory)
    }

    @Test
    fun version24ReconstructsPendingShipmentsAndKeepsCompletedTradesAsHistory() {
        val world = fixture(existingPost = true)
        val arrival = dispatch(world)
        val inTransit = migrateVersion24(world, "v24 en viaje")
        assertEquals(NeighborInventory(8, 0), inTransit.snapshot().colony!!.neighborInventory)

        for (session in listOf(world, inTransit)) {
            session.schedule(arrival, SetTerrain(post.x, post.y, Terrain.WATER))
        }
        verifyContinuation(world, inTransit, TradePact.TRAVEL_TICKS)
        val overdue = migrateVersion24(world, "v24 con puesto bloqueado")
        assertEquals(NeighborInventory(8, 6), overdue.snapshot().colony!!.neighborInventory)
        verifyContinuation(world, overdue, 1)

        world.schedule(world.snapshot().tick + 1, SetTerrain(post.x, post.y, Terrain.GRASS))
        world.advanceTicks(1)
        val completed = migrateVersion24(world, "v24 con entrega completada").snapshot().colony!!
        assertTrue(completed.tradePact!!.received)
        assertEquals(world.snapshot().colony!!.tradePolitics, completed.tradePolitics)
        assertEquals(NeighborInventory.INITIAL, completed.neighborInventory)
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

    private fun vote(world: WorldState, postId: Long, reserve: Int) =
        useCases.execute(Trade.VOTE, Trade.Proposal(world, postId, reserve))

    private fun fixture(
        existingPost: Boolean = false,
        food: Int = 16,
        hunger: Int = 0,
        role: Role = Role.HAUL,
        bushes: List<Cell> = emptyList(),
        neighborInventory: NeighborInventory = NeighborInventory.INITIAL,
    ): WorldState {
        val map = MapSnapshot(18, 12, List(18 * 12) { Terrain.GRASS })
        val buildings = mutableListOf(finished(3, BuildingType.DEPOT, Cell(2, 2)))
        val piles = mutableMapOf(
            firstFood to ItemStack(Resource.FOOD, food / 2),
            secondFood to ItemStack(Resource.FOOD, food - food / 2),
        )
        if (existingPost) buildings.add(finished(4, BuildingType.TRADE_POST, post))
        else piles[Cell(4, 3)] = ItemStack(Resource.WOOD, BuildingType.TRADE_POST.materialUnits)
        val colony = ColonySnapshot(
            trees = emptyMap(),
            bushes = bushes.associateWith { Bush(marked = false, units = 4) },
            piles = piles,
            stockpiles = emptyMap(),
            buildings = buildings,
            colonists = listOf(worker(1, "Alba", firstFood, hunger, role), worker(2, "Bruno", Cell(14, 9), hunger, role)),
            neighborInventory = neighborInventory,
        )
        return WorldState.restore(WorldSnapshot("Valle del Sauce", 0, 5, 42, 42, 1, map, emptyList(), colony))
    }

    private fun finished(id: Long, type: BuildingType, cell: Cell): Building =
        Building(id, type, cell, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)

    private fun worker(id: Long, name: String, cell: Cell, hunger: Int, role: Role): Colonist =
        Colonist(id, name, cell, role, null, 0, Job.IDLE, hunger, ColonySnapshot.MAX_HEALTH, Job.IDLE)

    private fun roundTrip(world: WorldState, name: String): WorldState {
        val file = directory.resolve("$name.mv.db")
        saves.save(file, world.snapshot())
        val loaded = saves.load(file)
        assertEquals(world.snapshot(), loaded)
        return WorldState.restore(loaded)
    }

    private fun dispatch(world: WorldState): Long {
        assertTrue(checkNotNull(vote(world, 4, reserve = 6)).approved)
        advanceUntil(world) { world.snapshot().colony!!.tradePact!!.arrivalTick != null }
        return checkNotNull(world.snapshot().colony!!.tradePact!!.arrivalTick)
    }

    private fun migrateVersion24(world: WorldState, name: String): WorldState {
        val base = directory.resolve(name)
        val file = directory.resolve("$name.mv.db")
        saves.save(file, world.snapshot())
        DriverManager.getConnection("jdbc:h2:file:$base", "sa", "").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("DROP TABLE trade_neighbor_inventory")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 24")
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
