package com.colonystories.simulation;

import com.colonystories.simulation.BuildingType.Layout;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Finished walls and doorways define rooms, independently of what can walk through them. */
final class Rooms {
    private final Map<Cell, Integer> sizes = new HashMap<>();

    Rooms(int width, int height, Collection<Layout> finished) {
        Set<Cell> walls = new HashSet<>();
        Set<Cell> doors = new HashSet<>();
        for (Layout layout : finished) {
            walls.addAll(layout.walls());
            if (layout.door() != null) doors.add(layout.door());
        }
        if (doors.isEmpty()) return;
        Set<Cell> visited = new HashSet<>(walls);
        visited.addAll(doors);
        for (Cell door : doors) {
            for (Cell adjacent : door.neighbors()) {
                if (!inside(adjacent, width, height) || !visited.add(adjacent)) continue;
                List<Cell> room = new ArrayList<>();
                var pending = new ArrayDeque<Cell>();
                pending.add(adjacent);
                boolean exterior = false;
                while (!pending.isEmpty()) {
                    Cell cell = pending.removeFirst();
                    room.add(cell);
                    for (Cell neighbor : cell.neighbors()) {
                        if (!inside(neighbor, width, height)) exterior = true;
                        else if (visited.add(neighbor)) pending.addLast(neighbor);
                    }
                }
                if (!exterior) {
                    for (Cell cell : room) sizes.put(cell, room.size());
                }
            }
        }
    }

    int sizeAt(Cell cell) {
        return sizes.getOrDefault(cell, 0);
    }

    private static boolean inside(Cell cell, int width, int height) {
        return cell.x() >= 0 && cell.x() < width && cell.y() >= 0 && cell.y() < height;
    }
}
