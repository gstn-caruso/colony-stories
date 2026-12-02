package com.colonystories.simulation;

import java.util.List;

public record MapSnapshot(int width, int height, List<Terrain> terrain) {
    public MapSnapshot {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Las dimensiones deben ser positivas");
        }
        int cellCount = Math.multiplyExact(width, height);
        terrain = List.copyOf(terrain);
        if (terrain.size() != cellCount) {
            throw new IllegalArgumentException("La cantidad de casillas no coincide con el mapa");
        }
    }

    public boolean contains(int x, int y) {
        return x >= 0 && y >= 0 && x < width && y < height;
    }

    public Terrain terrainAt(int x, int y) {
        if (!contains(x, y)) {
            throw new IllegalArgumentException("Casilla fuera del mapa: " + x + ", " + y);
        }
        return terrain.get(y * width + x);
    }
}
