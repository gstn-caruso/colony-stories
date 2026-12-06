package com.colonystories.simulation.construction

import com.colonystories.simulation.map.Cell
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.HashMap
import java.util.HashSet

/** Finished walls and doorways define rooms, independently of what can walk through them. */
internal class Rooms(width: Int, height: Int, finished: Collection<BuildingType.Layout>) {
    private val sizes: MutableMap<Cell, Int> = HashMap<Cell, Int>()

    init {
        val walls: MutableSet<Cell> = HashSet<Cell>()
        val doors: MutableSet<Cell> = HashSet<Cell>()
        for (layout in finished) {
            walls.addAll(layout.walls)
            if (layout.door != null) doors.add(layout.door)
        }
        val visited: MutableSet<Cell> = HashSet<Cell>(walls)
        visited.addAll(doors)
        for (door in doors) {
            for (adjacent in door.neighbors()) {
                if (!inside(adjacent, width, height) || !visited.add(adjacent)) continue
                val room: MutableList<Cell> = ArrayList<Cell>()
                val pending = ArrayDeque<Cell>()
                pending.add(adjacent)
                var exterior = false
                while (!pending.isEmpty()) {
                    val cell = pending.removeFirst()
                    room.add(cell)
                    for (neighbor in cell.neighbors()) {
                        if (!inside(neighbor, width, height)) exterior = true
                        else if (visited.add(neighbor)) pending.addLast(neighbor)
                    }
                }
                if (!exterior) {
                    for (cell in room) sizes.put(cell, room.size)
                }
            }
        }
    }

    fun sizeAt(cell: Cell?): Int {
        return sizes.getOrDefault(cell, 0)
    }

    companion object {
        private fun inside(cell: Cell, width: Int, height: Int): Boolean {
            return cell.x >= 0 && cell.x < width && cell.y >= 0 && cell.y < height
        }
    }
}
