package com.colonystories.simulation;

import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;

/** Estado mutable propiedad exclusiva del hilo que avanza la simulación. */
public final class WorldState {
    private final String name;
    private final long generationSeed;
    private final WorldMap map;
    private final StatefulRandom random;
    private final PriorityQueue<ScheduledCommand> pendingCommands;
    private final Colony colony;
    private long tick;
    private long nextEntityId;
    private long nextCommandSequence;

    private WorldState(WorldSnapshot snapshot) {
        if (snapshot.colony() != null) snapshot.colony().validate(snapshot.map(), snapshot.nextEntityId(), snapshot.tick());
        name = snapshot.name();
        generationSeed = snapshot.generationSeed();
        map = WorldMap.restore(snapshot.map());
        random = new StatefulRandom(snapshot.randomState());
        pendingCommands = new PriorityQueue<>(snapshot.pendingCommands());
        tick = snapshot.tick();
        nextEntityId = snapshot.nextEntityId();
        nextCommandSequence = snapshot.nextCommandSequence();
        colony = snapshot.colony() == null ? null : new Colony(map, snapshot.map().width(), snapshot.map().height(),
                generationSeed, snapshot.colony(), this::reserveEntityIds);
    }

    public static WorldState create(String name, int width, int height, long seed) {
        WorldMap map = new WorldMap(width, height, Terrain.SOIL);
        StatefulRandom random = new StatefulRandom(seed);
        Terrain[] types = Terrain.values();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                map.setTerrain(x, y, types[random.nextInt(types.length)]);
            }
        }
        // El escenario técnico mantiene el claro y la secuencia aleatoria originales.
        int centerX = width / 2;
        int centerY = height / 2;
        for (int y = Math.max(0, centerY - 1); y <= Math.min(height - 1, centerY + 1); y++) {
            for (int x = Math.max(0, centerX - 1); x <= Math.min(width - 1, centerX + 1); x++) {
                map.setTerrain(x, y, Terrain.SOIL);
            }
        }
        return restore(new WorldSnapshot(name, 0, 1, seed, random.state(), 1,
                map.snapshot(), List.of()));
    }

    public static WorldState newColony(String name, long seed) {
        return restore(Clearing.generate(name, seed));
    }

    public Colony colony() {
        if (colony == null) throw new IllegalStateException("El escenario técnico no tiene colonos");
        return colony;
    }

    public static WorldState restore(WorldSnapshot snapshot) {
        return new WorldState(Objects.requireNonNull(snapshot));
    }

    public long schedule(long atTick, WorldCommand command) {
        Objects.requireNonNull(command);
        if (atTick <= tick) {
            throw new IllegalArgumentException("La orden debe programarse para un tick futuro");
        }
        if (command instanceof WorldCommand.SetTerrain change
                && !map.contains(change.x(), change.y())) {
            throw new IllegalArgumentException("La orden apunta fuera del mapa");
        }
        long sequence = nextCommandSequence;
        long followingSequence = Math.incrementExact(sequence);
        pendingCommands.add(new ScheduledCommand(atTick, sequence, command));
        nextCommandSequence = followingSequence;
        return sequence;
    }

    public void advanceTicks(long count) {
        if (count < 0) {
            throw new IllegalArgumentException("La cantidad de ticks no puede ser negativa");
        }
        long endTick = Math.addExact(tick, count);
        while (tick < endTick) {
            long followingTick = tick + 1;
            while (!pendingCommands.isEmpty() && pendingCommands.peek().tick() <= followingTick) {
                WorldCommand command = pendingCommands.remove().command();
                if (command instanceof WorldCommand.SetTerrain change) {
                    Terrain previous = map.terrainAt(change.x(), change.y());
                    map.setTerrain(change.x(), change.y(), change.terrain());
                    if (colony != null && previous.movementTicks() != change.terrain().movementTicks()) {
                        colony.navigationChanged();
                    }
                }
            }
            if (colony != null) {
                long day = WorldCalendar.dayIndex(tick);
                if (day != WorldCalendar.dayIndex(followingTick)) {
                    colony.finishDay(WorldCalendar.day(day, generationSeed));
                }
                colony.tick(followingTick);
            }
            tick = followingTick;
        }
    }

    public long allocateEntityId() {
        return reserveEntityIds(1);
    }

    private long reserveEntityIds(int count) {
        long first = nextEntityId;
        nextEntityId = Math.addExact(first, count);
        return first;
    }

    public int nextRandomInt(int bound) {
        return random.nextInt(bound);
    }

    public WorldSnapshot snapshot() {
        return new WorldSnapshot(name, tick, nextEntityId, generationSeed, random.state(),
                nextCommandSequence, map.snapshot(), pendingCommands.stream().toList(),
                colony == null ? null : colony.snapshot());
    }
}
