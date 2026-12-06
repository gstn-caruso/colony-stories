package com.colonystories.simulation.navigation

import com.colonystories.simulation.map.Cell
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class RoutesTest {
    @Test
    fun searchesWeightedDestinationsInAnyOrderAndAllowsLeavingAnObstructedStart() {
        val costs = Routes.Costs(5, 3) { cell ->
            when {
                cell.y == 2 -> -1
                cell.y == 1 && cell.x in 1..3 -> 3
                else -> 1
            }
        }
        val start = Cell(0, 1)
        for (targets in listOf(listOf(Cell(4, 1) to 6, Cell(1, 1) to 3), listOf(Cell(1, 1) to 3, Cell(4, 1) to 6))) {
            val routes = Routes(costs, start)
            assertEquals(-1, routes.distance(Cell(4, 2)))
            for ((cell, ticks) in targets) assertEquals(ticks, routes.distance(cell))
            assertEquals(0, routes.distance(start))
        }
        val blocked = Cell(0, 2)
        assertEquals(-1, Routes(costs, blocked).distance(start))
        val leaving = Routes(costs, blocked, allowBlockedStart = true)
        assertEquals(0, leaving.distance(blocked))
        assertEquals(1, leaving.distance(start))
    }
}
