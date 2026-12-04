package com.colonystories.simulation;

import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** One Dijkstra search gives travel times to every candidate from the same origin. */
final class Routes {
    private record Arrival(Cell cell, int ticks) {}

    private final int width, height;
    private final int[] distance;

    Routes(int width, int height, Cell start, ToIntFunction<Cell> entryTicks) {
        this.width = width;
        this.height = height;
        distance = new int[width * height];
        Arrays.fill(distance, -1);
        if (!contains(start) || entryTicks.applyAsInt(start) < 0) return;
        var frontier = new PriorityQueue<Arrival>(Comparator.comparingInt(Arrival::ticks));
        frontier.add(new Arrival(start, 0));
        distance[index(start)] = 0;
        while (!frontier.isEmpty()) {
            Arrival arrival = frontier.remove();
            if (arrival.ticks() != distance(arrival.cell())) continue;
            for (Cell neighbor : arrival.cell().neighbors()) {
                if (!contains(neighbor)) continue;
                int step = entryTicks.applyAsInt(neighbor);
                if (step < 0) continue;
                int next = index(neighbor);
                int ticks = arrival.ticks() + step;
                if (distance[next] >= 0 && distance[next] <= ticks) continue;
                distance[next] = ticks;
                frontier.add(new Arrival(neighbor, ticks));
            }
        }
    }

    static Routes unweighted(int width, int height, Cell start, Predicate<Cell> open) {
        return new Routes(width, height, start, cell -> open.test(cell) ? 1 : -1);
    }

    int distance(Cell cell) {
        return contains(cell) ? distance[index(cell)] : -1;
    }

    private boolean contains(Cell cell) {
        return cell.x() >= 0 && cell.x() < width && cell.y() >= 0 && cell.y() < height;
    }

    private int index(Cell cell) {
        return cell.y() * width + cell.x();
    }
}
