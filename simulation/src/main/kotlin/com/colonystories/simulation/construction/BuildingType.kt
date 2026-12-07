package com.colonystories.simulation.construction

import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.NavigationSnapshot.Companion.COLONIST_POINTS_PER_TICK
import java.lang.IllegalArgumentException
import java.util.ArrayList
import java.util.List.copyOf as immutableList

enum class BuildingType(
    val label: String,
    val width: Int,
    val height: Int,
    val materialUnits: Int,
    val work: Int,
    val material: Resource,
    internal val floorEntryCost: Int? = null,
) {
    CABIN("Cabaña", 4, 3, 8, 32),
    DEPOT("Depósito", 5, 4, 12, 48),
    COOP("Gallinero", 4, 3, 6, 24),
    WALL("Pared", 1, 1, 1, 4),
    DOOR("Puerta", 1, 1, 2, 8),
    BED("Cama", 1, 2, 3, 12),
    WOOD_FLOOR("Piso de madera", 1, 1, 1, 4, Resource.WOOD, floorEntryCost = COLONIST_POINTS_PER_TICK / 2),
    STONE_FLOOR("Piso de piedra", 1, 1, 1, 6, Resource.STONE, floorEntryCost = COLONIST_POINTS_PER_TICK / 4),
    TRADE_POST("Puesto comercial", 1, 1, 4, 16),
    FAMILY_HOME("Vivienda familiar", 5, 4, 14, 56),
    SCHOOL("Escuela", 5, 4, 16, 64),
    REPAIR_WORKSHOP("Taller de reparación", 4, 3, 10, 40),
    CEMETERY("Cementerio", 4, 3, 12, 48, Resource.STONE),
    DIRT_FLOOR("Piso de tierra", 1, 1, 0, 2, Resource.WOOD, floorEntryCost = COLONIST_POINTS_PER_TICK * 3 / 4);

    fun definition() = ContentCatalog.BuildingDefinition(label, width, height, material, materialUnits, work)

    val wood: Int

    constructor(
        label: String,
        width: Int,
        height: Int,
        wood: Int,
        work: Int,
    ) : this(
        label,
        width,
        height,
        wood,
        work,
        Resource.WOOD,
    )

    init {
        wood = if (material == Resource.WOOD) materialUnits else 0
    }

    val isFloor: Boolean
        get() = floorEntryCost != null

    fun dismantleWork(): Int {
        return work / 2
    }

    fun salvageUnits(): Int {
        return (materialUnits + 1) / 2
    }

    fun width(rotation: Int): Int {
        return if (rotation % 2 == 0) width else height
    }

    fun height(rotation: Int): Int {
        return if (rotation % 2 == 0) height else width
    }

    data class Layout(
        val footprint: List<Cell>,
        val walls: List<Cell>,
        val inside: List<Cell>,
        val door: Cell?,
        val approach: Cell?,
        val blocked: List<Cell>,
        val workStands: List<Cell>,
        val graveStands: List<Cell> = emptyList(),
    ) {
        fun needsClearingAt(cell: Cell?): Boolean {
            return cell == approach || footprint.contains(cell)
        }

        fun outsideStands(): List<Cell> =
            footprint.flatMap(Cell::neighbors).distinct().filterNot(footprint::contains)

        // For a cemetery, blocked cells are the graves in stable row-major order.
        fun graveAccess(slot: Int): Cell = graveStands[slot]

        internal fun entrances(): List<Cell> {
            if (graveStands.isNotEmpty()) return inside
            if (approach != null) return listOf(approach)
            if (door != null) return listOf(door)
            if (footprint.size > 1) return bedEntrances()
            return workStands
        }

        internal fun bedEntrances(): List<Cell> =
            footprint.first().neighbors().filterNot(footprint::contains)
    }

    fun layout(origin: Cell, rotation: Int, definition: ContentCatalog.BuildingDefinition = definition()): Layout {
        require(!(rotation < 0 || rotation > 3)) { "Giro inválido" }
        if (this == CEMETERY) {
            val cells = (0..2).flatMap { y -> (0..3).map { x -> rotate(origin, x, y, rotation) } }
            val graves = listOf(0, 1, 2, 8, 9, 10).map(cells::get)
            val paths = cells - graves.toSet()
            val stands = listOf(4, 5, 6, 4, 5, 6).map(cells::get)
            return Layout(cells, emptyList(), paths, null, null, graves, paths, stands)
        }
        if (!hasRoof()) return pieceLayout(origin, rotation)
        val footprint: MutableList<Cell> = ArrayList<Cell>()
        val walls: MutableList<Cell> = ArrayList<Cell>()
        val inside: MutableList<Cell> = ArrayList<Cell>()
        val width = definition.width
        val height = definition.height
        val door = rotate(origin, 1, 0, rotation, width, height)
        for (y in 0..<height) {
            for (x in 0..<width) {
                val cell = rotate(origin, x, y, rotation, width, height)
                footprint.add(cell)
                if (x > 0 && y > 0 && x < width - 1 && y < height - 1) {
                    inside.add(cell)
                } else if (cell != door) {
                    walls.add(cell)
                }
            }
        }
        return BuildingType.Layout(
            immutableList(footprint),
            immutableList(walls),
            immutableList(inside),
            door,
            rotate(origin, 1, -1, rotation, width, height),
            immutableList(walls),
            immutableList(inside),
        )
    }

    fun hasRoof(): Boolean {
        return ROOFED.contains(this)
    }

    private fun pieceLayout(origin: Cell, rotation: Int): Layout {
        if (isFloor || this == TRADE_POST) {
            val stands: MutableList<Cell> = ArrayList<Cell>()
            stands.add(origin)
            stands.addAll(origin.neighbors())
            return BuildingType.Layout(
                listOf(origin),
                mutableListOf<Cell>(),
                emptyList(),
                null,
                null,
                mutableListOf<Cell>(),
                immutableList(stands),
            )
        }
        // The first cell of the bed is its foot, where a resting colonist enters.
        val footprint: List<Cell> =
            if (this == BED) listOf(rotate(origin, 0, 0, rotation), rotate(origin, 0, 1, rotation))
            else listOf(origin)
        val stands = footprint.flatMap(Cell::neighbors).filterNot(footprint::contains).distinct()
        val walls = if (this == WALL) footprint else mutableListOf<Cell>()
        return Layout(
            footprint,
            walls,
            mutableListOf<Cell>(),
            if (this == DOOR) origin else null,
            null,
            if (this == DOOR) mutableListOf<Cell>() else footprint,
            stands,
        )
    }

    private fun rotate(origin: Cell, x: Int, y: Int, rotation: Int, width: Int = this.width, height: Int = this.height): Cell {
        return when (rotation) {
            0 -> origin.plus(x, y)
            1 -> origin.plus(height - 1 - y, x)
            2 -> origin.plus(width - 1 - x, height - 1 - y)
            3 -> origin.plus(y, width - 1 - x)
            else -> throw IllegalArgumentException("Giro inválido")
        }
    }

    companion object {
        val ROOFED: List<BuildingType> = listOf(CABIN, DEPOT, COOP, FAMILY_HOME, SCHOOL, REPAIR_WORKSHOP)
    }
}
