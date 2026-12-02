package com.colonystories.simulation;

import java.util.Arrays;
import java.util.function.Predicate;

/** A four-neighbour flood gives shortest paths to every candidate job in one pass. */
final class Routes {
    private final int width, height;
    private final int[] distance, first;

    Routes(int width, int height, Cell start, Predicate<Cell> open) {
        this.width = width;
        this.height = height;
        int size = width * height;
        distance = new int[size];
        first = new int[size];
        Arrays.fill(distance, -1);
        if (!open.test(start)) return;
        int[] queue = new int[size];
        int origin = index(start);
        queue[0] = origin;
        distance[origin] = 0;
        first[origin] = origin;
        int tail = 1;
        for (int head = 0; head < tail; head++) {
            int current = queue[head];
            Cell cell = new Cell(current % width, current / width);
            for (Cell neighbor : cell.neighbors()) {
                if (!contains(neighbor)) continue;
                int next = index(neighbor);
                if (distance[next] >= 0 || !open.test(neighbor)) continue;
                distance[next] = distance[current] + 1;
                first[next] = current == origin ? next : first[current];
                queue[tail++] = next;
            }
        }
    }

    int distance(Cell cell) {
        return contains(cell) ? distance[index(cell)] : -1;
    }

    Cell step(Cell destination) {
        if (distance(destination) < 0) return null;
        int next = first[index(destination)];
        return new Cell(next % width, next / width);
    }

    private boolean contains(Cell cell) {
        return cell.x() >= 0 && cell.x() < width && cell.y() >= 0 && cell.y() < height;
    }

    private int index(Cell cell) {
        return cell.y() * width + cell.x();
    }
}
