package com.colonystories.simulation.construction

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.DoorState
import com.colonystories.simulation.map.Cell
import java.util.TreeMap

/** Mantiene las obras y las estructuras en orden de ID junto con sus índices de ocupación y paso. */
internal class ColonyBuildings(
    state: ColonySnapshot,
    private val width: Int,
    private val height: Int,
) {
    private val sites = TreeMap<Long, Building>()
    private val layouts = HashMap<Long, BuildingType.Layout>()
    private val structures = HashMap<Cell, Long>()
    private val floors = HashMap<Cell, Long>()
    private val blocked = HashSet<Cell>()
    private val doors = TreeMap(state.doors)
    private val usedDoors = HashSet<Long>()
    private val dismantling = TreeMap(state.dismantling)
    private var rooms: Rooms? = null

    val all: Collection<Building> get() = sites.values
    val doorStates: Map<Long, DoorState> get() = doors
    val dismantlingProgress: Map<Long, Int> get() = dismantling

    init {
        for (site in state.buildings) {
            add(site)
            if (site.complete) blocked.addAll(layout(site.id).blocked)
        }
    }

    operator fun get(id: Long): Building? = sites[id]

    fun requireSite(id: Long): Building = sites.getValue(id)

    fun layout(id: Long): BuildingType.Layout = layouts.getValue(id)

    fun buildingAt(cell: Cell?): Building? = structures[cell]?.let(::requireSite)

    fun floorAt(cell: Cell?): Building? = floors[cell]?.let(::requireSite)

    fun isBedFoot(cell: Cell?): Boolean {
        val site = buildingAt(cell)
        return site != null && site.complete && site.type == BuildingType.BED &&
            layout(site.id).footprint.first() == cell
    }

    fun add(site: Building) {
        val layout = site.layout()
        sites[site.id] = site
        layouts[site.id] = layout
        val occupancy = occupancy(site.type)
        for (cell in layout.footprint) occupancy[cell] = site.id
    }

    /** Aplica actualizaciones de progreso, materiales, desgaste o dueño que conservan la huella. */
    fun update(site: Building) {
        sites[site.id] = site
    }

    fun remove(site: Building): BuildingType.Layout {
        val layout = checkNotNull(layouts.remove(site.id))
        sites.remove(site.id)
        val occupancy = occupancy(site.type)
        for (cell in layout.footprint) occupancy.remove(cell)
        doors.remove(site.id)
        usedDoors.remove(site.id)
        dismantling.remove(site.id)
        if (site.complete) {
            blocked.removeAll(layout.blocked)
            invalidateRooms(layout)
        }
        return layout
    }

    private fun occupancy(type: BuildingType): MutableMap<Cell, Long> =
        if (type.isFloor) floors else structures

    fun blocks(cell: Cell?): Boolean = cell in blocked

    fun addPlannedObstacles(cells: MutableSet<Cell>) {
        for (layout in layouts.values) cells.addAll(layout.blocked)
    }

    fun activateFootprint(layout: BuildingType.Layout) {
        blocked.addAll(layout.blocked)
        invalidateRooms(layout)
    }

    private fun invalidateRooms(layout: BuildingType.Layout) {
        if (layout.walls.isNotEmpty() || layout.door != null) rooms = null
    }

    fun roomSize(cell: Cell?): Int {
        val current = rooms ?: Rooms(width, height, all.filter(Building::complete).map { layout(it.id) })
            .also { rooms = it }
        return current.sizeAt(cell)
    }

    fun doorwayAt(cell: Cell): Building? {
        val site = buildingAt(cell) ?: return null
        return site.takeIf { it.id in doors && cell == layout(it.id).door }
    }

    fun doorState(id: Long): DoorState? = doors[id]

    fun setDoorState(id: Long, state: DoorState) {
        doors[id] = state
    }

    fun clearDoorUse() {
        usedDoors.clear()
    }

    fun recordDoorUse(cell: Cell): Building? {
        val site = doorwayAt(cell) ?: return null
        usedDoors.add(site.id)
        return site
    }

    fun closeUnusedDoors(occupied: (Cell) -> Boolean, onClose: (Cell) -> Unit) {
        doors.replaceAll { id, state ->
            if ((state != DoorState.AUTO_OPEN && state != DoorState.CLOSING) || id in usedDoors) {
                return@replaceAll state
            }
            val door = checkNotNull(layout(id).door)
            if (occupied(door)) return@replaceAll state
            onClose(door)
            DoorState.CLOSED
        }
    }

    fun isDismantling(site: Building): Boolean = site.id in dismantling

    fun dismantlingAt(cell: Cell?): Boolean =
        structures[cell]?.let(dismantling::containsKey) == true ||
            floors[cell]?.let(dismantling::containsKey) == true

    fun setDismantlingProgress(id: Long, progress: Int) {
        dismantling[id] = progress
    }

    fun cancelDismantling(id: Long): Boolean = dismantling.remove(id) != null

    fun activeLayout(id: Long): BuildingType.Layout? =
        sites[id]?.takeUnless(::isDismantling)?.let { layout(it.id) }

    fun depots(): Sequence<Building> =
        all.asSequence().filter(::isActiveDepot)

    fun isDepotStorage(cell: Cell): Boolean {
        val site = buildingAt(cell) ?: return false
        return isActiveDepot(site) && cell in layout(site.id).inside
    }

    private fun isActiveDepot(site: Building): Boolean =
        site.type == BuildingType.DEPOT && site.complete && !isDismantling(site)
}
