package com.colonystories.simulation

import java.util.PriorityQueue

/** One Dijkstra search gives travel times to every candidate from the same origin. */
internal class Routes(
    private val width: Int,
    private val height: Int,
    start: Cell,
    entryTicks: (Cell) -> Int,
) {
    private data class Arrival(val cell: Cell, val ticks: Int)

    private val distance = IntArray(width * height) { -1 }

    init {
        if (contains(start) && entryTicks(start) >= 0) solve(start, entryTicks)
    }

    private fun solve(start: Cell, entryTicks: (Cell) -> Int) {
        val frontier = PriorityQueue(compareBy(Arrival::ticks))
        frontier.add(Arrival(start, 0))
        distance[index(start)] = 0
        while (frontier.isNotEmpty()) {
            val arrival = frontier.remove()
            if (arrival.ticks != distance(arrival.cell)) continue
            for (neighbor in arrival.cell.neighbors()) {
                if (!contains(neighbor)) continue
                val step = entryTicks(neighbor)
                if (step < 0) continue
                val next = index(neighbor)
                val ticks = arrival.ticks + step
                if (distance[next] >= 0 && distance[next] <= ticks) continue
                distance[next] = ticks
                frontier.add(Arrival(neighbor, ticks))
            }
        }
    }

    fun distance(cell: Cell?): Int =
        if (cell != null && contains(cell)) distance[index(cell)] else -1

    private fun contains(cell: Cell): Boolean = cell.x in 0 until width && cell.y in 0 until height

    private fun index(cell: Cell): Int = cell.y * width + cell.x

    companion object {
        fun unweighted(width: Int, height: Int, start: Cell, open: (Cell) -> Boolean): Routes =
            Routes(width, height, start) { cell -> if (open(cell)) 1 else -1 }
    }
}
