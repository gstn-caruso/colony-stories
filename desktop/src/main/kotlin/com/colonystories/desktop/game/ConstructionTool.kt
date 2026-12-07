package com.colonystories.desktop.game

import com.colonystories.simulation.colony.Colony.Placement
import com.colonystories.simulation.colony.Colony.Trace
import com.colonystories.simulation.colony.Colony.TraceShape
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.RoomPlan
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.construction.Blueprints
import com.colonystories.usecases.construction.Blueprints.PlacementRequest
import com.colonystories.usecases.construction.Blueprints.RoomRequest
import com.colonystories.usecases.construction.Blueprints.TraceRequest

/** Keeps the selected blueprint and interprets construction gestures from the map. */
internal class ConstructionTool {
    data class TraceGesture(val type: BuildingType, val from: Cell, val to: Cell, val shape: TraceShape) {
        fun request(world: WorldState): TraceRequest = TraceRequest(world, type, from, to, shape)
    }

    var blueprint = BuildingType.CABIN
        private set
    var rotation = 0
        private set
    var floorShape = TraceShape.FILL
        private set
    var drawingRoom = false
        private set
    var roomDraft: RoomPlan? = null
        private set
    var traceAnchor: Cell? = null
        private set

    private var tracePlacedAt: Cell? = null
    private var pointPlacement: Placement? = null

    var trace: Trace? = null
        private set
    val placement: Placement? get() = trace?.placement ?: pointPlacement
    val usesTrace: Boolean get() = !drawingRoom && (blueprint == BuildingType.WALL || blueprint.isFloor)

    fun chooseBlueprint(type: BuildingType) {
        blueprint = type
        drawingRoom = false
        clearGesture()
        if (type == BuildingType.DOOR) rotation %= 2
    }

    fun chooseFloorShape(shape: TraceShape) {
        floorShape = shape
        clearTrace()
    }

    fun beginRoom() {
        drawingRoom = true
        clearGesture()
    }

    fun draftRoom(room: RoomPlan) {
        roomDraft = room
    }

    fun finishRoom() {
        roomDraft = null
    }

    fun clearGesture() {
        roomDraft = null
        clearTrace()
    }

    private fun clearTrace() {
        traceAnchor = null
        tracePlacedAt = null
    }

    fun movePointer() {
        tracePlacedAt = null
    }

    fun rotate(): Boolean {
        if (drawingRoom || usesTrace) return false
        rotation = (rotation + 1) % (if (blueprint == BuildingType.DOOR) 2 else 4)
        return true
    }

    fun clearPreview() {
        pointPlacement = null
        trace = null
    }

    fun updatePreview(queries: ColonyQueries, from: Cell?, to: Cell, shift: Boolean) {
        clearPreview()
        val draft = roomDraft
        if (drawingRoom) {
            if (draft != null && draft.doorRotation(to) >= 0) {
                pointPlacement = queries.query(Blueprints.PREVIEW_ROOM) { RoomRequest(it, draft, to) }
            } else if (draft == null && from != null && from != to) {
                pointPlacement = queries.query(Blueprints.PREVIEW_ROOM) { RoomRequest(it, RoomPlan(from, to), null) }
            }
        } else if (usesTrace) {
            if (to == tracePlacedAt && from == null && !shift) return
            previewTrace(queries, traceGesture(from, to, shift))
        } else {
            pointPlacement = queries.query(Blueprints.PREVIEW) { placementRequest(it, to) }
        }
    }

    fun placementRequest(world: WorldState, cell: Cell): PlacementRequest = PlacementRequest(world, blueprint, cell, rotation)

    fun traceGesture(from: Cell?, to: Cell, shift: Boolean): TraceGesture {
        val start = from ?: to
        val extendsTrace = shift && start == to
        val shape = when {
            extendsTrace || blueprint == BuildingType.WALL -> TraceShape.LINE
            floorShape == TraceShape.FILL && start != to -> TraceShape.LINE
            else -> floorShape
        }
        val origin = if (extendsTrace) traceAnchor ?: start else start
        return TraceGesture(blueprint, origin, to, shape)
    }

    fun previewTrace(queries: ColonyQueries, gesture: TraceGesture): Trace {
        val preview = queries.query(Blueprints.PREVIEW_TRACE, gesture::request)
        trace = preview
        return preview
    }

    fun recordTrace(gesture: TraceGesture, cells: List<Cell>) {
        traceAnchor = if (gesture.shape == TraceShape.LINE) cells.lastOrNull() ?: gesture.to else gesture.to
        tracePlacedAt = gesture.to
    }
}
