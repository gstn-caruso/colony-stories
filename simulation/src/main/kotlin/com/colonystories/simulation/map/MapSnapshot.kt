package com.colonystories.simulation.map

import java.util.List.copyOf as immutableList
import java.util.Map.copyOf as immutableMap

@ConsistentCopyVisibility
data class MapSnapshot
private constructor(
    val width: Int,
    val height: Int,
    val terrain: List<Terrain>,
    val groundWear: Map<Cell, GroundWear>,
) {
    init {
        require(width > 0 && height > 0) { "Las dimensiones deben ser positivas" }
        require(terrain.size == Math.multiplyExact(width, height)) {
            "La cantidad de casillas no coincide con el mapa"
        }
        for (cell in groundWear.keys) {
            require(terrainAt(cell.x, cell.y).canWear()) { "Desgaste sobre terreno inválido" }
        }
    }

    fun contains(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height

    fun terrainAt(x: Int, y: Int): Terrain {
        require(contains(x, y)) { "Casilla fuera del mapa: $x, $y" }
        return terrain[y * width + x]
    }

    companion object {
        operator fun invoke(
            width: Int,
            height: Int,
            terrain: List<Terrain>,
            groundWear: Map<Cell, GroundWear> = emptyMap(),
        ): MapSnapshot = MapSnapshot(width, height, immutableList(terrain), immutableMap(groundWear))
    }
}
