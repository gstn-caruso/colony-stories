package com.colonystories.simulation

class WorldMap(private val width: Int, private val height: Int, initialTerrain: Terrain) {
    init {
        require(width > 0 && height > 0) { "Las dimensiones deben ser positivas" }
    }

    private val terrain = Array(Math.multiplyExact(width, height)) { initialTerrain }

    fun contains(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height

    fun terrainAt(x: Int, y: Int): Terrain = terrain[index(x, y)]

    fun setTerrain(x: Int, y: Int, value: Terrain) {
        terrain[index(x, y)] = value
    }

    fun snapshot(): MapSnapshot = MapSnapshot(width, height, terrain.asList())

    private fun index(x: Int, y: Int): Int {
        require(contains(x, y)) { "Casilla fuera del mapa: $x, $y" }
        return y * width + x
    }

    companion object {
        fun restore(snapshot: MapSnapshot): WorldMap =
            WorldMap(snapshot.width, snapshot.height, Terrain.SOIL).apply {
                snapshot.terrain.forEachIndexed { index, value -> terrain[index] = value }
            }
    }
}
