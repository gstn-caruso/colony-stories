package com.colonystories.simulation;

public enum Terrain {
    SOIL(1),
    GRASS(1),
    SAND(2),
    STONE(2),
    WATER(-1);

    private final int movementTicks;

    Terrain(int movementTicks) {
        this.movementTicks = movementTicks;
    }

    public boolean walkable() {
        return movementTicks > 0;
    }

    int movementTicks() {
        return movementTicks;
    }
}
