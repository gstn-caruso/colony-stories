package com.colonystories.simulation;

import java.util.List;

public record Cell(int x, int y) implements Comparable<Cell> {
    public Cell plus(int dx, int dy) {
        return new Cell(x + dx, y + dy);
    }

    public List<Cell> neighbors() {
        return List.of(plus(0, -1), plus(1, 0), plus(0, 1), plus(-1, 0));
    }

    int distanceTo(Cell other) {
        return Math.abs(x - other.x) + Math.abs(y - other.y);
    }

    @Override
    public int compareTo(Cell other) {
        int row = Integer.compare(y, other.y);
        return row == 0 ? Integer.compare(x, other.x) : row;
    }
}
