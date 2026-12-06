package com.colonystories.simulation.map

enum class Terrain(private val movementTicks: Int) {
    SOIL(1),
    GRASS(1),
    SAND(2),
    STONE(2),
    WATER(-1);

    fun walkable(): Boolean {
        return movementTicks > 0
    }

    fun movementTicks(): Int {
        return movementTicks
    }

    internal fun canWear(): Boolean = this == SOIL || this == GRASS

    internal companion object {
        const val MAX_MOVEMENT_TICKS = 100
    }
}
