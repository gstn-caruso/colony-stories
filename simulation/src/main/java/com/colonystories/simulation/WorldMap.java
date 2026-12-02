package com.colonystories.simulation;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class WorldMap {
    private final int width;
    private final int height;
    private final Terrain[] terrain;

    public WorldMap(int width, int height, Terrain initialTerrain) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Las dimensiones deben ser positivas");
        }
        this.width = width;
        this.height = height;
        this.terrain = new Terrain[Math.multiplyExact(width, height)];
        Arrays.fill(terrain, Objects.requireNonNull(initialTerrain));
    }

    public static WorldMap restore(MapSnapshot snapshot) {
        WorldMap map = new WorldMap(snapshot.width(), snapshot.height(), Terrain.SOIL);
        for (int i = 0; i < map.terrain.length; i++) {
            map.terrain[i] = snapshot.terrain().get(i);
        }
        return map;
    }

    public boolean contains(int x, int y) {
        return x >= 0 && y >= 0 && x < width && y < height;
    }

    public Terrain terrainAt(int x, int y) {
        return terrain[index(x, y)];
    }

    public void setTerrain(int x, int y, Terrain value) {
        terrain[index(x, y)] = Objects.requireNonNull(value);
    }

    public MapSnapshot snapshot() {
        return new MapSnapshot(width, height, List.copyOf(Arrays.asList(terrain)));
    }

    private int index(int x, int y) {
        if (!contains(x, y)) {
            throw new IllegalArgumentException("Casilla fuera del mapa: " + x + ", " + y);
        }
        return y * width + x;
    }
}
