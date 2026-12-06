package com.colonystories.simulation.navigation

import com.colonystories.simulation.map.Cell

/** Manhattan distance to the nearest marked cell, ignoring terrain and obstacles. */
internal class TrailDistances(private val width: Int, height: Int, marked: Set<Cell>) {
    val markedCount = marked.size
    private val distances = IntArray(width * height) { Int.MAX_VALUE - 1 }

    init {
        for (cell in marked) distances[index(cell)] = 0
        for (index in distances.indices) {
            if (index % width != 0) relax(index, index - 1)
            if (index >= width) relax(index, index - width)
        }
        for (index in distances.lastIndex downTo 0) {
            if (index % width != width - 1) relax(index, index + 1)
            if (index < distances.size - width) relax(index, index + width)
        }
    }

    operator fun get(cell: Cell): Int = distances[index(cell)]

    private fun index(cell: Cell): Int = cell.y * width + cell.x

    private fun relax(index: Int, neighbor: Int) {
        distances[index] = minOf(distances[index], distances[neighbor] + 1)
    }
}
