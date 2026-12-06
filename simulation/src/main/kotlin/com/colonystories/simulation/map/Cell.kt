package com.colonystories.simulation.map

import kotlin.math.abs

data class Cell(val x: Int, val y: Int) : Comparable<Cell> {
    fun plus(dx: Int, dy: Int): Cell = Cell(x + dx, y + dy)

    fun neighbors(): List<Cell> = listOf(plus(0, -1), plus(1, 0), plus(0, 1), plus(-1, 0))

    fun distanceTo(other: Cell): Int = abs(x - other.x) + abs(y - other.y)

    override fun compareTo(other: Cell): Int {
        val row = y.compareTo(other.y)
        return if (row != 0) row else x.compareTo(other.x)
    }
}
