package com.colonystories.simulation.construction

import com.colonystories.simulation.colony.Colony.Placement
import com.colonystories.simulation.colony.Colony.Trace
import com.colonystories.simulation.colony.Colony.TraceShape
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.navigation.Routes
import java.util.ArrayDeque
import kotlin.math.abs

/** Valida el espacio para obras nuevas y la disponibilidad de las obras para seguir trabajando. */
internal class ConstructionPlanning(
    private val map: WorldMap,
    private val catalog: ContentCatalog,
    private val buildings: ColonyBuildings,
    private val economy: Economy,
    private val people: Collection<Colonist>,
    private val anyoneCanReach: (List<Cell>) -> Boolean,
) {
    private val resources = economy.view()

    fun preview(type: BuildingType, origin: Cell, rotation: Int): Placement {
        val proposal = type.layout(origin, rotation, catalog.buildings.getValue(type))
        val ground = previewGround(type, proposal.footprint)
        if (!ground.valid()) return ground
        if (type.isFloor) return previewFloor(type, origin)
        val approach = proposal.approach
        if (approach != null) {
            val facing = buildings.buildingAt(approach)?.let { buildings.layout(it.id) }
            if (facing != null && facing.approach == proposal.door && facing.door == approach)
                return Placement(approach, "Las dos entradas quedarían cerradas")
        }
        val doorSides =
            if (type == BuildingType.DOOR) doorSides(origin, rotation) else emptyList()
        return previewAccess(
            proposal.footprint,
            proposal.blocked,
            proposal.entrances(),
            approach ?: origin,
            approach = approach,
            doorSides = doorSides,
        )
    }

    fun previewRoom(room: RoomPlan, door: Cell?): Placement {
        if (!map.contains(room.min.x, room.min.y)) return Placement(room.min, "Fuera del mapa")
        if (!map.contains(room.max.x, room.max.y)) return Placement(room.max, "Fuera del mapa")
        if (room.max.x - room.min.x < 2 || room.max.y - room.min.y < 2)
            return Placement(
                room.min,
                "Dibujá al menos 3 × 3 casillas",
            )
        val perimeter = room.perimeter()
        val ground = previewGround(BuildingType.WALL, perimeter)
        if (!ground.valid() || door == null) return ground
        val rotation = room.doorRotation(door)
        if (rotation < 0) return Placement(door, "Elegí un lado del cuarto entre las esquinas")
        val walls = perimeter.filter { it != door }
        return previewAccess(
            perimeter,
            walls,
            listOf(door),
            door,
            doorSides = doorSides(door, rotation),
            wallPieces = walls,
        )
    }

    fun previewTrace(
        type: BuildingType,
        from: Cell,
        to: Cell,
        shape: TraceShape,
    ): Trace {
        require(type.isFloor || (type == BuildingType.WALL && shape == TraceShape.LINE)) {
            "Trazado inválido"
        }
        if (!map.contains(from.x, from.y))
            return Trace(emptyList(), 0, Placement(from, "Fuera del mapa"))
        if (!map.contains(to.x, to.y)) return Trace(emptyList(), 0, Placement(to, "Fuera del mapa"))
        if (shape == TraceShape.FILL && !openForFloorFill(to)) {
            var reason = previewGround(type, listOf(to)).reason
            if (reason.isEmpty()) reason = "Elegí suelo libre para rellenar"
            return Trace(emptyList(), 0, Placement(to, reason))
        }
        val cells =
            when (shape) {
                TraceShape.LINE -> lineCells(type, from, to)
                TraceShape.AREA -> areaCells(from, to)
                TraceShape.FILL -> fillCells(to)
            }
        var placement = Placement(null, "")
        if (!cells.isEmpty())
            placement = if (type.isFloor) previewFloorTrace(type, cells) else previewWallTrace(cells)
        return Trace(cells, cells.size * catalog.buildings.getValue(type).units, placement)
    }

    private fun lineCells(type: BuildingType, from: Cell, to: Cell): MutableList<Cell> {
        val horizontal = abs(to.x - from.x)
        val vertical = abs(to.y - from.y)
        val end = if (horizontal >= vertical) Cell(to.x, from.y) else Cell(from.x, to.y)
        val dx = Integer.compare(end.x, from.x)
        val dy = Integer.compare(end.y, from.y)
        val anchor = if (type.isFloor) buildings.floorAt(from) else buildings.buildingAt(from)
        val reuseAnchor = anchor != null && anchor.type == type && !buildings.isDismantling(anchor)
        val cells: MutableList<Cell> = ArrayList<Cell>()
        if (!reuseAnchor) cells.add(from)
        var cell = from
        while (cell != end) {
            cell = cell.plus(dx, dy)
            cells.add(cell)
        }
        return cells
    }

    private fun fillCells(start: Cell): MutableList<Cell> {
        val cells: MutableList<Cell> = ArrayList<Cell>()
        val visited: MutableSet<Cell> = HashSet<Cell>()
        val pending = ArrayDeque<Cell>()
        visited.add(start)
        pending.add(start)
        while (!pending.isEmpty()) {
            val cell = pending.removeFirst()
            cells.add(cell)
            for (neighbor in cell.neighbors()) {
                if (visited.add(neighbor) && openForFloorFill(neighbor)) pending.addLast(neighbor)
            }
        }
        return cells
    }

    private fun openForFloorFill(cell: Cell): Boolean {
        if (!map.contains(cell.x, cell.y) || !terrainWalkable(cell) || buildings.floorAt(cell) != null)
            return false
        val structure = buildings.buildingAt(cell)
        if (structure == null) return true
        val layout: BuildingType.Layout = buildings.layout(structure.id)
        return !layout.walls.contains(cell) && cell != layout.door
    }

    private fun previewFloorTrace(type: BuildingType, cells: List<Cell>): Placement {
        for (cell in cells) {
            val ground = previewGround(type, listOf(cell))
            if (!ground.valid()) return ground
            val access = previewFloor(type, cell)
            if (!access.valid()) return access
        }
        return Placement(null, "")
    }

    private fun previewFloor(type: BuildingType, cell: Cell): Placement {
        val structure = buildings.buildingAt(cell)
        if (resources.foodPlots.containsKey(cell) && structure == null) return Placement(cell, "Hay un cultivo")
        if (!anyoneCanReach(type.layout(cell, 0).workStands))
            return Placement(
                cell,
                "No hay acceso al piso",
            )
        return Placement(null, "")
    }

    private fun previewWallTrace(cells: List<Cell>): Placement {
        val ground = previewGround(BuildingType.WALL, cells)
        if (!ground.valid()) return ground
        val access = wallAccess(cells)
        if (access.valid()) return access
        for (length in 1..cells.size) {
            val prefix = wallAccess(cells.subList(0, length))
            if (!prefix.valid()) return Placement(cells.get(length - 1), prefix.reason)
        }
        return access
    }

    private fun wallAccess(cells: List<Cell>): Placement {
        val entries = cells.flatMap(Cell::neighbors).distinct()
        return previewAccess(cells, cells, entries, cells.first(), wallPieces = cells)
    }

    private fun previewGround(type: BuildingType, footprint: List<Cell>): Placement {
        for (cell in footprint) {
            if (!map.contains(cell.x, cell.y)) return Placement(cell, "Fuera del mapa")
            if (!terrainWalkable(cell)) return Placement(cell, "Hay agua")
            val onLayer = if (type.isFloor) buildings.floorAt(cell) else buildings.buildingAt(cell)
            val otherLayer = if (type.isFloor) buildings.buildingAt(cell) else buildings.floorAt(cell)
            if (onLayer != null || hasActiveWork(otherLayer))
                return Placement(cell, "Hay otra obra o edificio")
        }
        return Placement(null, "")
    }

    private fun previewAccess(
        footprint: List<Cell>,
        newBlocked: List<Cell>,
        entries: List<Cell>,
        focus: Cell,
        approach: Cell? = null,
        doorSides: List<Cell> = emptyList(),
        wallPieces: List<Cell> = emptyList(),
    ): Placement {
        val plannedBlocked: MutableSet<Cell> = HashSet<Cell>(newBlocked)
        buildings.addPlannedObstacles(plannedBlocked)
        val clearedGround: MutableSet<Cell> = HashSet<Cell>(footprint)
        if (approach != null) clearedGround.add(approach)
        for (site in buildings.all) {
            if (site.complete) continue
            val layout: BuildingType.Layout = buildings.layout(site.id)
            clearedGround.addAll(layout.footprint)
            if (layout.approach != null) clearedGround.add(layout.approach)
        }
        val openAfterClearing = { cell: Cell ->
            map.contains(cell.x, cell.y) &&
                terrainWalkable(cell) &&
                !buildings.blocks(cell) &&
                (clearedGround.contains(cell) || (!resources.trees.containsKey(cell) && !resources.rocks.containsKey(cell)))
        }
        val open = { cell: Cell -> openAfterClearing(cell) && !plannedBlocked.contains(cell) }
        val openEntries = entries.filter(open)
        if (openEntries.isEmpty()) return Placement(focus, "Entrada inaccesible")

        // A resident on a cell that stays passable determines which component to search.
        val resident = people.firstOrNull { open(it.position) }
        val starts = if (resident == null) openEntries else listOf(resident.position)
        val costs = Routes.Costs(map.width, map.height) { cell -> if (open(cell)) 1 else -1 }
        val explored = mutableListOf<Routes>()
        var firstFailure: Placement? = null
        for (start in starts) {
            if (explored.any { it.distance(start) >= 0 }) continue
            val future = Routes(costs, start)
            val entry = openEntries.firstOrNull { future.distance(it) >= 0 } ?: break
            val check = checkFutureAccess(
                future,
                entry,
                focus,
                plannedBlocked,
                openAfterClearing,
                doorSides,
                wallPieces,
            )
            if (check.valid()) return check
            if (firstFailure == null) firstFailure = check
            explored.add(future)
        }
        return firstFailure ?: Placement(focus, "Entrada inaccesible")
    }

    private fun checkFutureAccess(
        future: Routes,
        entry: Cell,
        focus: Cell,
        plannedBlocked: Set<Cell>,
        openAfterClearing: (Cell) -> Boolean,
        doorSides: List<Cell>,
        wallPieces: List<Cell>,
    ): Placement {
        for (side in doorSides) {
            if (future.distance(side) < 0)
                return Placement(side, "Dejá paso a ambos lados de la puerta")
        }
        for (wall in wallPieces) {
            if (wall.neighbors().none { cell: Cell -> future.distance(cell) >= 0 })
                return Placement(wall, "Dejá paso junto a cada pieza")
        }
        var beforeWalls: Routes? = null
        for (person in people) {
            var canReach = future.distance(person.position) >= 0
            if (!canReach && plannedBlocked.contains(person.position)) {
                if (buildings.isBedFoot(person.position)) {
                    canReach =
                        person.position.neighbors().any { cell: Cell -> future.distance(cell) >= 0 }
                } else if (!buildings.blocks(person.position)) {
                    if (beforeWalls == null)
                        beforeWalls = Routes.unweighted(map.width, map.height, entry, openAfterClearing)
                    canReach = beforeWalls.distance(person.position) >= 0
                }
            }
            if (!canReach) return Placement(focus, "Entrada inaccesible")
        }
        for (site in buildings.all) {
            if (site.complete && site.type.isFloor) continue
            if (site.complete && site.type == BuildingType.WALL && !site.needsRepair() && !buildings.isDismantling(site))
                continue
            val layout: BuildingType.Layout = buildings.layout(site.id)
            if (layout.entrances().none { cell: Cell -> future.distance(cell) >= 0 })
                return Placement(layout.approach ?: layout.footprint.first(), "Bloquea otra entrada")
        }
        return Placement(null, "")
    }

    fun hasActiveWork(site: Building?): Boolean {
        return site != null &&
            (!site.complete ||
                buildings.isDismantling(site) ||
                site.delivered > 0 ||
                people.any { person: Colonist ->
                    val job = person.job
                    job.buildingId == site.id && (job.transfers() || job.action == Action.WORK)
                })
    }

    fun hasOtherLayerWork(site: Building): Boolean {
        return buildings.layout(site.id)
            .footprint
            .any { cell ->
                val other = if (site.type.isFloor) buildings.buildingAt(cell) else buildings.floorAt(cell)
                hasActiveWork(other)
            }
    }

    fun canReceiveMaterials(site: Building, carrier: Colonist, job: Job): Boolean =
        (!site.complete || site.needsRepair()) &&
            !buildings.isDismantling(site) &&
            !hasOtherLayerWork(site) &&
            job.resource == site.material() &&
            economy.unreservedMaterialNeeded(site, carrier.id) >= job.units &&
            !economy.reservedStand(carrier, job.destinationCell)

    private fun doorSides(door: Cell, rotation: Int): List<Cell> {
        val dx = rotation % 2
        val dy = 1 - dx
        return listOf(door.plus(dx, dy), door.plus(-dx, -dy))
    }

    private fun areaCells(from: Cell, to: Cell): MutableList<Cell> {
        val cells: MutableList<Cell> = ArrayList<Cell>()
        val area = RoomPlan(from, to)
        for (y in area.min.y..area.max.y) {
            for (x in area.min.x..area.max.x) cells.add(Cell(x, y))
        }
        return cells
    }

    private fun terrainWalkable(cell: Cell): Boolean =
        catalog.terrain.getValue(map.terrainAt(cell.x, cell.y)) > 0
}
