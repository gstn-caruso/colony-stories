package com.colonystories.simulation;

public enum Terrain {
    SOIL(true),
    GRASS(true),
    SAND(true),
    STONE(true),
    WATER(false);

    private final boolean walkable;

    Terrain(boolean walkable) {
        this.walkable = walkable;
    }

    public boolean walkable() {
        return walkable;
    }
}
