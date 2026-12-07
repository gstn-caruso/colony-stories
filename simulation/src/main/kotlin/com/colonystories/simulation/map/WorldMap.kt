package com.colonystories.simulation.map

import com.colonystories.simulation.navigation.TrailDistances

/** Actualiza el terreno y acumula el desgaste que convierte el tránsito en senderos. */
class WorldMap(internal val width: Int, internal val height: Int, initialTerrain: Terrain) {
    init {
        require(width > 0 && height > 0) { "Las dimensiones deben ser positivas" }
    }

    private val terrain = Array(Math.multiplyExact(width, height)) { initialTerrain }
    private val groundWear = mutableMapOf<Cell, GroundWear>()
    private val marked = mutableSetOf<Cell>()
    private var distances: TrailDistances? = null

    fun contains(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height

    fun terrainAt(x: Int, y: Int): Terrain = terrain[index(x, y)]

    /** Returns whether the replacement removed a trail mark. */
    fun setTerrain(x: Int, y: Int, value: Terrain): Boolean {
        val index = index(x, y)
        if (terrain[index] == value) return false
        terrain[index] = value
        return groundWear.isNotEmpty() && clearWear(Cell(x, y))
    }

    internal fun recordFootstep(cell: Cell) {
        val previous = groundWear[cell]
        groundWear[cell] = GroundWear(previous?.wear ?: 0, Math.incrementExact(previous?.footsteps ?: 0))
    }

    internal fun markedTrails(): Set<Cell> = marked

    internal fun needsTrailRepair(cell: Cell): Boolean = groundWear[cell]?.needsTrailRepair() == true

    internal fun repairTrail(cell: Cell) {
        groundWear[cell] = groundWear.getValue(cell).repairTrail()
    }

    internal fun clearWear(cell: Cell): Boolean {
        groundWear.remove(cell)
        if (!marked.remove(cell)) return false
        distances = null
        return true
    }

    internal fun finishWearDay(): Boolean {
        var marksChanged = false
        val entries = groundWear.entries.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            val cell = entry.key
            val next = entry.value.finishDay()
            if (next == null) entries.remove() else entry.setValue(next)
            val changed = if (next != null && next.intensity > 0) marked.add(cell) else marked.remove(cell)
            marksChanged = marksChanged || changed
        }
        if (marksChanged) distances = null
        return marksChanged
    }

    internal fun trailDistances(): TrailDistances? {
        if (marked.isEmpty()) return null
        return distances ?: TrailDistances(width, height, marked).also { distances = it }
    }

    fun snapshot(): MapSnapshot = MapSnapshot(width, height, terrain.asList(), groundWear)

    private fun index(x: Int, y: Int): Int {
        require(contains(x, y)) { "Casilla fuera del mapa: $x, $y" }
        return y * width + x
    }

    companion object {
        fun restore(snapshot: MapSnapshot): WorldMap =
            WorldMap(snapshot.width, snapshot.height, Terrain.SOIL).apply {
                snapshot.terrain.forEachIndexed { index, value -> terrain[index] = value }
                groundWear.putAll(snapshot.groundWear)
                snapshot.groundWear.filterValues { it.intensity > 0 }.keys.forEach(marked::add)
            }
    }
}
