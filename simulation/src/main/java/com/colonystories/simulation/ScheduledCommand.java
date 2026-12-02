package com.colonystories.simulation;

import java.util.Objects;

public record ScheduledCommand(long tick, long sequence, WorldCommand command)
        implements Comparable<ScheduledCommand> {
    public ScheduledCommand {
        if (tick < 1 || sequence < 1) {
            throw new IllegalArgumentException("Tick y secuencia deben ser positivos");
        }
        Objects.requireNonNull(command);
    }

    @Override
    public int compareTo(ScheduledCommand other) {
        int byTick = Long.compare(tick, other.tick);
        return byTick != 0 ? byTick : Long.compare(sequence, other.sequence);
    }
}
