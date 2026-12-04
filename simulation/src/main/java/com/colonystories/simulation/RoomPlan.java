package com.colonystories.simulation;

import java.util.ArrayList;
import java.util.List;

/** An outline drawn before choosing the position of its door. */
public record RoomPlan(Cell min, Cell max) {
    public RoomPlan {
        Cell first = min;
        min = new Cell(Math.min(first.x(), max.x()), Math.min(first.y(), max.y()));
        max = new Cell(Math.max(first.x(), max.x()), Math.max(first.y(), max.y()));
    }

    public List<Cell> perimeter() {
        List<Cell> cells = new ArrayList<>();
        for (int y = min.y(); y <= max.y(); y++) {
            for (int x = min.x(); x <= max.x(); x++) {
                if (x == min.x() || x == max.x() || y == min.y() || y == max.y()) cells.add(new Cell(x, y));
            }
        }
        return cells;
    }

    public int doorRotation(Cell door) {
        if (door.x() > min.x() && door.x() < max.x() && (door.y() == min.y() || door.y() == max.y())) return 0;
        if (door.y() > min.y() && door.y() < max.y() && (door.x() == min.x() || door.x() == max.x())) return 1;
        return -1;
    }
}
