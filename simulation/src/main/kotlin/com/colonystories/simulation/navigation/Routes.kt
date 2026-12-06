package com.colonystories.simulation.navigation

import com.colonystories.simulation.map.Cell

/** Travel times from one origin, extending a Dijkstra search as destinations are queried. */
internal class Routes(
    private val costs: Costs,
    start: Cell,
    allowBlockedStart: Boolean = false,
) {
    /** Immutable entry costs for one version of the map, shared by searches from different origins. */
    class Costs(val width: Int, val height: Int, entryTicks: (Cell) -> Int) {
        private val ticks = IntArray(width * height) { index ->
            entryTicks(Cell(index % width, index / width))
        }

        val size get() = ticks.size
        val buckets = maxOf(1, ticks.max() + 1)

        operator fun get(index: Int): Int = ticks[index]

        fun index(cell: Cell): Int =
            if (cell.x in 0 until width && cell.y in 0 until height) cell.y * width + cell.x else -1
    }

    private val distances = IntArray(costs.size) { -1 }
    private val links = IntArray(costs.size)
    private val frontier = IntArray(costs.buckets) { -1 }
    private var nextTicks = 0
    private var pending = 0

    init {
        val origin = costs.index(start)
        if (origin >= 0 && (allowBlockedStart || costs[origin] >= 0)) enqueue(origin, 0)
    }

    fun distance(cell: Cell?): Int {
        val target = cell?.let(costs::index) ?: return -1
        if (target < 0) return -1
        if (costs[target] < 0) return distances[target]
        while (distances[target] < 0 && pending > 0) expandNext()
        return distances[target]
    }

    private fun expandNext() {
        var bucket = nextTicks % frontier.size
        while (frontier[bucket] < 0) {
            nextTicks++
            bucket = nextTicks % frontier.size
        }
        val cell = frontier[bucket]
        frontier[bucket] = links[cell]
        pending--

        val column = cell % costs.width
        if (cell >= costs.width) visit(cell - costs.width)
        if (column + 1 < costs.width) visit(cell + 1)
        if (cell + costs.width < costs.size) visit(cell + costs.width)
        if (column > 0) visit(cell - 1)
    }

    private fun visit(cell: Int) {
        val step = costs[cell]
        // Every edge entering a cell has the same cost, so the first discovery is optimal.
        if (step >= 0 && distances[cell] < 0) enqueue(cell, nextTicks + step)
    }

    private fun enqueue(cell: Int, ticks: Int) {
        val bucket = ticks % frontier.size
        distances[cell] = ticks
        links[cell] = frontier[bucket]
        frontier[bucket] = cell
        pending++
    }

    companion object {
        fun unweighted(width: Int, height: Int, start: Cell, open: (Cell) -> Boolean): Routes =
            Routes(Costs(width, height) { cell -> if (open(cell)) 1 else -1 }, start)
    }
}
