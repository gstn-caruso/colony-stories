package com.colonystories.simulation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public record ScarcityMemory(List<Long> maximumHungerTicks, Map<Long, Integer> sharesReceived,
        RationDecision lastDecision) {
    private static final int HUNGER_MEMORY_LIMIT = 8;
    private static final int HUNGER_MEMORY_DURATION = 12 * WorldCalendar.TICKS_PER_DAY;
    public static final ScarcityMemory EMPTY = new ScarcityMemory(List.of(), Map.of(), null);

    public ScarcityMemory {
        maximumHungerTicks = List.copyOf(maximumHungerTicks);
        sharesReceived = Map.copyOf(sharesReceived);
        if (maximumHungerTicks.size() > HUNGER_MEMORY_LIMIT) {
            throw new IllegalArgumentException("Demasiados recuerdos de hambre");
        }
        long previous = -1;
        for (long tick : maximumHungerTicks) {
            if (tick <= previous) throw new IllegalArgumentException("Recuerdo de hambre fuera de orden");
            previous = tick;
        }
        for (var entry : sharesReceived.entrySet()) {
            if (entry.getKey() < 1 || entry.getValue() < 1) {
                throw new IllegalArgumentException("Experiencia de cesión inválida");
            }
        }
    }

    int sharingBonus() {
        long received = sharesReceived.values().stream().mapToLong(Integer::longValue).sum();
        return (int) Math.min(2, received / 2);
    }

    int reciprocityBonus(long otherId) {
        return Math.min(2, sharesReceived.getOrDefault(otherId, 0));
    }

    int hungerPenalty(long tick) {
        return (int) maximumHungerTicks.stream().filter(memory -> tick - memory < HUNGER_MEMORY_DURATION)
                .limit(2).count();
    }

    ScarcityMemory rememberHunger(long tick) {
        var memories = new ArrayList<>(maximumHungerTicks);
        if (memories.size() == HUNGER_MEMORY_LIMIT) memories.removeFirst();
        memories.add(tick);
        return new ScarcityMemory(memories, sharesReceived, lastDecision);
    }

    ScarcityMemory receiveShare(long giverId) {
        var received = new HashMap<>(sharesReceived);
        int previous = received.getOrDefault(giverId, 0);
        received.put(giverId, (int) Math.min(Integer.MAX_VALUE, previous + 1L));
        return new ScarcityMemory(maximumHungerTicks, received, lastDecision);
    }

    ScarcityMemory withDecision(RationDecision decision) {
        return new ScarcityMemory(maximumHungerTicks, sharesReceived, decision);
    }
}
