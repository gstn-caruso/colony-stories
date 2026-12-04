package com.colonystories.simulation;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record WorldSnapshot(
        String name,
        long tick,
        long nextEntityId,
        long generationSeed,
        long randomState,
        long nextCommandSequence,
        MapSnapshot map,
        List<ScheduledCommand> pendingCommands,
        ColonySnapshot colony) {

    public WorldSnapshot(String name, long tick, long nextEntityId, long generationSeed, long randomState,
                         long nextCommandSequence, MapSnapshot map, List<ScheduledCommand> pendingCommands) {
        this(name, tick, nextEntityId, generationSeed, randomState, nextCommandSequence, map, pendingCommands, null);
    }

    public WorldSnapshot {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("El mundo necesita un nombre");
        }
        if (tick < 0 || nextEntityId < 1 || nextCommandSequence < 1) {
            throw new IllegalArgumentException("Reloj o contadores inválidos");
        }
        Objects.requireNonNull(map);
        pendingCommands = List.copyOf(pendingCommands).stream().sorted().toList();
        Set<Long> sequences = new HashSet<>();
        for (ScheduledCommand scheduled : pendingCommands) {
            if (scheduled.tick() <= tick || scheduled.sequence() >= nextCommandSequence
                    || !sequences.add(scheduled.sequence())) {
                throw new IllegalArgumentException("Cola de órdenes inconsistente");
            }
            if (scheduled.command() instanceof WorldCommand.SetTerrain change
                    && !map.contains(change.x(), change.y())) {
                throw new IllegalArgumentException("Una orden apunta fuera del mapa");
            }
        }
    }

    public WorldCalendar.Reading calendar() {
        return WorldCalendar.at(tick, generationSeed);
    }

    /** Supplies for a colony saved before food and hunger existed. */
    public WorldSnapshot withLegacyFoodSupplies() {
        if (colony == null) return this;
        return new WorldSnapshot(name, tick, nextEntityId, generationSeed, randomState,
                nextCommandSequence, map, pendingCommands, Clearing.supplyLegacyColony(map, colony));
    }

    public WorldSnapshot withStartingRocks() {
        if (colony == null) return this;
        return new WorldSnapshot(name, tick, nextEntityId, generationSeed, randomState,
                nextCommandSequence, map, pendingCommands, Clearing.addStartingRocks(map, colony));
    }
}
