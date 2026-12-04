package com.colonystories.simulation;

import com.colonystories.simulation.NavigationSnapshot.Visit;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.ToIntFunction;

/** A colonist's resumable A* search and the steps still to be walked. */
final class Navigator {
    static final int CELLS_PER_TICK = 256;

    enum Result { FOUND, PENDING, UNREACHABLE }

    private Cell goal;
    private final ArrayDeque<Cell> route = new ArrayDeque<>();
    private Search search;
    private int stepTicks;

    Navigator(NavigationSnapshot state) {
        if (state == null) return;
        goal = state.goal();
        route.addAll(state.route());
        stepTicks = state.stepTicks();
        if (!state.search().isEmpty()) {
            search = new Search(goal);
            for (Visit visit : state.search()) search.discover(visit);
        }
    }

    NavigationSnapshot snapshot() {
        if (goal == null) return null;
        List<Visit> visits = search == null ? List.of() : search.visits.values().stream().map(Node::visit).toList();
        return new NavigationSnapshot(goal, List.copyOf(route), visits, stepTicks);
    }

    void clear() {
        goal = null;
        search = null;
        route.clear();
        stepTicks = 0;
    }

    void invalidate() {
        if (stepTicks == 0) {
            clear();
        } else {
            // Keep a step already in progress. Its entry cost is checked again before crossing.
            Cell next = route.removeFirst();
            route.clear();
            route.add(next);
        }
    }

    void doorChanged(Cell door, boolean opened) {
        if (search != null) {
            if (search.visits.containsKey(door) || (opened && door.neighbors().stream().anyMatch(search::explored))) {
                clear();
            }
        } else if (opened || route.contains(door)) {
            invalidate();
        }
    }

    Result find(Cell start, Cell destination, ToIntFunction<Cell> entryTicks) {
        if (entryTicks.applyAsInt(start) < 0 || entryTicks.applyAsInt(destination) < 0) {
            clear();
            return Result.UNREACHABLE;
        }
        if (!destination.equals(goal) || (!route.isEmpty() && entryTicks.applyAsInt(route.getFirst()) < 0)) clear();
        if (!route.isEmpty()) return Result.FOUND;
        if (search == null) {
            goal = destination;
            search = new Search(goal);
            search.discover(new Visit(start, null, 0, false));
        }
        for (int explored = 0; explored < CELLS_PER_TICK && !search.frontier.isEmpty(); explored++) {
            Node current = search.frontier.pollFirst();
            if (current.cell.equals(goal)) {
                for (Node node = current; node.previous != null; node = search.visits.get(node.previous)) {
                    route.addFirst(node.cell);
                }
                search = null;
                return Result.FOUND;
            }
            current.explored = true;
            search.expand(current, entryTicks);
        }
        if (!search.frontier.isEmpty()) return Result.PENDING;
        clear();
        return Result.UNREACHABLE;
    }

    Cell nextStep() {
        return route.peekFirst();
    }

    Cell walk(int terrainTicks) {
        if (++stepTicks < terrainTicks) return null;
        Cell next = route.removeFirst();
        stepTicks = 0;
        if (route.isEmpty()) goal = null;
        return next;
    }

    private static final class Search {
        private final Cell goal;
        private final Map<Cell, Node> visits = new LinkedHashMap<>();
        private final TreeSet<Node> frontier = new TreeSet<>(Comparator
                .comparingLong((Node node) -> (long) node.ticks + node.remaining)
                .thenComparingInt(node -> node.remaining)
                .thenComparingInt(node -> node.order));

        Search(Cell goal) {
            this.goal = goal;
        }

        void discover(Visit visit) {
            Node node = new Node(visit, goal, visits.size());
            visits.put(node.cell, node);
            if (!node.explored) frontier.add(node);
        }

        boolean explored(Cell cell) {
            Node node = visits.get(cell);
            return node != null && node.explored;
        }

        void expand(Node current, ToIntFunction<Cell> entryTicks) {
            for (Cell neighbor : current.cell.neighbors()) {
                int step = entryTicks.applyAsInt(neighbor);
                if (step < 0) continue;
                int ticks = current.ticks + step;
                Node known = visits.get(neighbor);
                if (known == null) {
                    discover(new Visit(neighbor, current.cell, ticks, false));
                } else if (!known.explored && ticks < known.ticks) {
                    frontier.remove(known);
                    known.ticks = ticks;
                    known.previous = current.cell;
                    frontier.add(known);
                }
            }
        }
    }

    private static final class Node {
        private final Cell cell;
        private final int remaining, order;
        private Cell previous;
        private int ticks;
        private boolean explored;

        Node(Visit visit, Cell goal, int order) {
            cell = visit.cell();
            remaining = cell.distanceTo(goal);
            this.order = order;
            previous = visit.previous();
            ticks = visit.ticks();
            explored = visit.explored();
        }

        Visit visit() {
            return new Visit(cell, previous, ticks, explored);
        }
    }
}
