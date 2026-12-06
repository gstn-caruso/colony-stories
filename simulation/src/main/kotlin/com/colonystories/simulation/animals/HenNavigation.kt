package com.colonystories.simulation.animals

import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.Routes

/** Reutiliza los costos de viaje de las gallinas hasta que cambia el paso. */
internal class HenNavigation(
    private val width: Int,
    private val height: Int,
    val movementTicks: (Cell) -> Int,
) {
    private var routeCosts: Routes.Costs? = null

    fun accessChanged() {
        routeCosts = null
    }

    fun entryTicks(start: Cell): (Cell) -> Int = { cell ->
        val ticks = movementTicks(cell)
        if (cell == start && ticks < 0) 1 else ticks
    }

    fun routesFrom(start: Cell): Routes {
        val costs = routeCosts ?: Routes.Costs(width, height, movementTicks).also { routeCosts = it }
        return Routes(costs, start, allowBlockedStart = true)
    }

    fun reachableCells(access: Routes): Sequence<Cell> =
        (0 until height).asSequence().flatMap { y ->
            (0 until width).asSequence().map { x -> Cell(x, y) }
        }.filter { movementTicks(it) > 0 && access.distance(it) >= 0 }
}
