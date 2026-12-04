package com.colonystories.simulation;

import java.util.List;
import java.util.Objects;

public record NavigationSnapshot(Cell goal, List<Cell> route, List<Visit> search, int stepTicks) {
    public NavigationSnapshot {
        Objects.requireNonNull(goal);
        route = List.copyOf(route);
        search = List.copyOf(search);
        if (route.isEmpty() == search.isEmpty() || stepTicks < 0 || stepTicks > 1
                || (route.isEmpty() && stepTicks != 0)
                || (!route.isEmpty() && !route.getLast().equals(goal) && !(route.size() == 1 && stepTicks > 0))) {
            throw new IllegalArgumentException("Estado de navegación inválido");
        }
    }

    /** Listed in discovery order, including settled visits needed to reconstruct a route. */
    public record Visit(Cell cell, Cell previous, int ticks, boolean explored) {
        public Visit {
            Objects.requireNonNull(cell);
            if (ticks < 0 || (previous == null) != (ticks == 0)) {
                throw new IllegalArgumentException("Visita de navegación inválida");
            }
        }
    }
}
