package com.colonystories.simulation.construction

import com.colonystories.simulation.map.Cell

/** An outline drawn before choosing the position of its door. */
@ConsistentCopyVisibility
data class RoomPlan private constructor(val min: Cell, val max: Cell) {
    fun perimeter(): List<Cell> = buildList {
        for (y in min.y..max.y) {
            for (x in min.x..max.x) {
                if (x == min.x || x == max.x || y == min.y || y == max.y) add(Cell(x, y))
            }
        }
    }

    fun doorRotation(door: Cell): Int =
        when {
            door.x > min.x && door.x < max.x && (door.y == min.y || door.y == max.y) -> 0
            door.y > min.y && door.y < max.y && (door.x == min.x || door.x == max.x) -> 1
            else -> -1
        }

    companion object {
        operator fun invoke(min: Cell, max: Cell): RoomPlan =
            RoomPlan(
                Cell(minOf(min.x, max.x), minOf(min.y, max.y)),
                Cell(maxOf(min.x, max.x), maxOf(min.y, max.y)),
            )
    }
}
