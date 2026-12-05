package com.colonystories

import com.colonystories.construction.Blueprints
import com.colonystories.economy.Trade
import com.colonystories.economy.internal.ItemStack
import com.colonystories.economy.internal.Resource
import com.colonystories.persistence.H2SaveRepository
import com.colonystories.simulation.BuildingType
import com.colonystories.simulation.Cell
import com.colonystories.simulation.ColonySnapshot
import com.colonystories.simulation.ColonySnapshot.Action
import com.colonystories.simulation.ColonySnapshot.Building
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.ColonySnapshot.Job
import com.colonystories.simulation.ColonySnapshot.Role
import com.colonystories.simulation.MapSnapshot
import com.colonystories.simulation.Terrain
import com.colonystories.simulation.TradePact
import com.colonystories.simulation.WorldSnapshot
import com.colonystories.simulation.WorldState
import java.nio.file.Path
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
        assertFalse(useCases.execute(Trade.ACCEPT, request))
        advanceUntil(world) { world.colony().buildingAt(post)?.complete == true }

        assertEquals(8, useCases.execute(Trade.OFFER, request).freeRations)
        assertTrue(useCases.execute(Trade.ACCEPT, request))
        assertFalse(useCases.execute(Trade.ACCEPT, request))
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
        assertEquals(2, dispatched.colony!!.unitsAt(firstFood, Resource.FOOD) +
            dispatched.colony!!.unitsAt(secondFood, Resource.FOOD))
        assertFalse(useCases.execute(Trade.CANCEL, request))
        assertFalse(world.colony().designateDismantling(postId))

        val inTransit = roundTrip(world, "viaje")
        verifyContinuation(world, inTransit, TradePact.TRAVEL_TICKS - 1)
        assertEquals(0, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))
        verifyContinuation(world, inTransit, 1)
        assertTrue(world.snapshot().colony!!.tradePact!!.received)
        assertEquals(TradePact.WOOD, world.snapshot().colony!!.unitsAt(post, Resource.WOOD))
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
    }

    @Test
    fun cancelsAPartialLoadAndReturnsFoodWithoutSendingWood() {
        val world = fixture(existingPost = true)
        val request = Trade.Request(world, 4)
        assertTrue(useCases.execute(Trade.ACCEPT, request))
        advanceUntil(world) {
            world.snapshot().colony!!.tradePact!!.stagedRations in 1..<TradePact.RATIONS
        }
        val staged = world.snapshot().colony!!.tradePact!!.stagedRations
        assertTrue(useCases.execute(Trade.CANCEL, request))
        assertEquals(staged, world.snapshot().colony!!.unitsAt(post, Resource.FOOD))
        assertEquals(null, world.snapshot().colony!!.tradePact)
        val resumed = roundTrip(world, "cancelado")
        verifyContinuation(world, resumed, TradePact.TRAVEL_TICKS)
        val state = world.snapshot().colony!!
        assertEquals(8, state.piles.values.filter { it.resource == Resource.FOOD }.sumOf { it.units } +
            state.colonists.filter { it.cargoType == Resource.FOOD }.sumOf { it.cargo })
        assertTrue(state.piles.values.none { it.resource == Resource.WOOD })
    }

    private fun fixture(existingPost: Boolean = false): WorldState {
        val map = MapSnapshot(18, 12, List(18 * 12) { Terrain.GRASS })
        val buildings = mutableListOf(finished(3, BuildingType.DEPOT, Cell(2, 2)))
        val piles = mutableMapOf(
            firstFood to ItemStack(Resource.FOOD, 4),
            secondFood to ItemStack(Resource.FOOD, 4),
        )
        if (existingPost) buildings.add(finished(4, BuildingType.TRADE_POST, post))
        else piles[Cell(4, 3)] = ItemStack(Resource.WOOD, BuildingType.TRADE_POST.materialUnits)
        val colony = ColonySnapshot(
            trees = emptyMap(),
            bushes = emptyMap(),
            piles = piles,
            stockpiles = emptyMap(),
            buildings = buildings,
            colonists = listOf(worker(1, "Alba", firstFood), worker(2, "Bruno", Cell(14, 9))),
        )
        return WorldState.restore(WorldSnapshot("Valle del Sauce", 0, 5, 42, 42, 1, map, emptyList(), colony))
    }

    private fun finished(id: Long, type: BuildingType, cell: Cell): Building =
        Building(id, type, cell, 0, true, 0, 0, ColonySnapshot.FULL_CONDITION)

    private fun worker(id: Long, name: String, cell: Cell): Colonist =
        Colonist(id, name, cell, Role.HAUL, null, 0, Job.IDLE, 0, ColonySnapshot.MAX_HEALTH, Job.IDLE)

    private fun roundTrip(world: WorldState, name: String): WorldState {
        val file = directory.resolve("$name.mv.db")
        saves.save(file, world.snapshot())
        val loaded = saves.load(file)
        assertEquals(world.snapshot(), loaded)
        return WorldState.restore(loaded)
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
