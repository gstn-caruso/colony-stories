package com.colonystories.usecases.economy

import com.colonystories.simulation.economy.StockPriority
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases

/** Area commands visit the clipped rectangle in map row order. */
object Designations {
    enum class StockFilter(val label: String) {
        ANY("Todo"),
        WOOD("Madera"),
        FOOD("Comida"),
        STONE("Piedra"),
    }

    enum class Crop(val label: String) {
        VEGETABLE("Huerta de lechuga"),
        ORCHARD("Manzano injertado"),
    }

    data class AreaRequest(val world: WorldState, val area: Area)

    data class StockRequest(val world: WorldState, val area: Area, val filter: StockFilter, val priority: StockPriority = StockPriority.NORMAL)

    data class PlantRequest(val world: WorldState, val area: Area, val crop: Crop)

    data class Removal(val world: WorldState, val cell: Cell)

    val MARK_TREES = UseCases.Command<AreaRequest, Effects>("economy.markTrees")
    val MARK_BUSHES = UseCases.Command<AreaRequest, Effects>("economy.markBushes")
    val MARK_ROCKS = UseCases.Command<AreaRequest, Effects>("economy.markRocks")
    val ADD_STOCKPILES = UseCases.Command<StockRequest, Effects>("economy.addStockpiles")
    val CLEAR = UseCases.Command<AreaRequest, Effects>("economy.clear")
    val PLANT = UseCases.Command<PlantRequest, Effects>("economy.plant")
    val REMOVE_PLANTING = UseCases.Command<Removal, Boolean>("economy.removePlanting")

    data class Area(val from: Cell, val to: Cell, val map: MapSnapshot) {
        internal fun cells(): List<Cell> = buildList {
            val rows = maxOf(0, minOf(from.y, to.y))..minOf(map.height - 1, maxOf(from.y, to.y))
            val columns = maxOf(0, minOf(from.x, to.x))..minOf(map.width - 1, maxOf(from.x, to.x))
            for (y in rows) {
                for (x in columns) add(Cell(x, y))
            }
        }
    }

    data class Effects(
        val trees: Int = 0,
        val bushes: Int = 0,
        val stockpiles: Int = 0,
        val plantings: Int = 0,
        val rocks: Int = 0,
    ) {
        fun changed(): Boolean =
            trees > 0 || bushes > 0 || stockpiles > 0 || plantings > 0 || rocks > 0
    }

    fun register(useCases: UseCases) {
        useCases.register(MARK_TREES) { input ->
            val colony = input.world.colony()
            Effects(trees = input.area.cells().count { colony.markTree(it, true) })
        }
        useCases.register(MARK_BUSHES) { input ->
            val colony = input.world.colony()
            Effects(bushes = input.area.cells().count { colony.markBush(it, true) })
        }
        useCases.register(MARK_ROCKS) { input ->
            val colony = input.world.colony()
            Effects(rocks = input.area.cells().count { colony.markRock(it, true) })
        }
        useCases.register(ADD_STOCKPILES) { input ->
            val colony = input.world.colony()
            val filter =
                when (input.filter) {
                    StockFilter.ANY -> Stockpile.ANY
                    StockFilter.WOOD -> Stockpile.WOOD
                    StockFilter.FOOD -> Stockpile.FOOD
                    StockFilter.STONE -> Stockpile.STONE
                }
            Effects(stockpiles = input.area.cells().count { colony.addStockpile(it, filter, input.priority) })
        }
        useCases.register(CLEAR, ::clear)
        useCases.register(PLANT) { input ->
            val colony = input.world.colony()
            val kind =
                when (input.crop) {
                    Crop.VEGETABLE -> FoodPlot.Kind.VEGETABLE
                    Crop.ORCHARD -> FoodPlot.Kind.ORCHARD
                }
            Effects(plantings = input.area.cells().count { colony.plant(it, kind) })
        }
        useCases.register(REMOVE_PLANTING) { it.world.colony().removePlanting(it.cell) }
    }

    private fun clear(input: AreaRequest): Effects {
        val colony = input.world.colony()
        var trees = 0
        var bushes = 0
        var stockpiles = 0
        var rocks = 0
        for (cell in input.area.cells()) {
            if (colony.markTree(cell, false)) trees++
            if (colony.markBush(cell, false)) bushes++
            if (colony.markRock(cell, false)) rocks++
            if (colony.removeStockpile(cell)) stockpiles++
        }
        return Effects(trees, bushes, stockpiles, rocks = rocks)
    }
}
