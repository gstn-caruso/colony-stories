package com.colonystories.usecases.construction

import com.colonystories.simulation.colony.Colony
import com.colonystories.simulation.colony.Colony.TraceShape
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.RoomPlan
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases

/** Ofrece las operaciones de previsualizar, colocar y retirar obras de la colonia. */
object Blueprints {
    data class PlacementRequest(
        val world: WorldState,
        val type: BuildingType,
        val origin: Cell,
        val rotation: Int,
    )

    data class RoomRequest(val world: WorldState, val room: RoomPlan, val door: Cell?)

    data class BedOwnership(val world: WorldState, val bedId: Long, val ownerId: Long)

    data class RoomProbe(val world: WorldState, val cell: Cell)

    data class Cancellation(val world: WorldState, val buildingId: Long)

    data class ClearanceRequest(val world: WorldState, val buildingId: Long)

    data class SalvageRequest(val world: WorldState, val buildingId: Long)

    data class TraceRequest(
        val world: WorldState,
        val type: BuildingType,
        val from: Cell,
        val to: Cell,
        val shape: TraceShape = TraceShape.defaultFor(type),
    )

    data class DoorRequest(val world: WorldState, val buildingId: Long, val open: Boolean)

    data class WorkplaceSlots(val world: WorldState, val buildingId: Long, val slots: Int)

    data class DismantlingRequest(
        val world: WorldState,
        val buildingId: Long,
        val designated: Boolean,
    )

    val PREVIEW = UseCases.Key<PlacementRequest, Colony.Placement>("construction.preview")
    val PLACE = UseCases.Command<PlacementRequest, Long>("construction.place")
    val PREVIEW_ROOM = UseCases.Key<RoomRequest, Colony.Placement>("construction.previewRoom")
    val PLACE_ROOM = UseCases.Command<RoomRequest, Long>("construction.placeRoom")
    val ASSIGN_BED_OWNER = UseCases.Command<BedOwnership, Boolean>("construction.assignBedOwner")
    val ROOM_SIZE = UseCases.Key<RoomProbe, Int>("construction.roomSize")
    val CANCEL = UseCases.Command<Cancellation, Boolean>("construction.cancel")
    val NEEDS_CLEARING = UseCases.Key<ClearanceRequest, Boolean>("construction.needsClearing")
    val PREVIEW_TRACE = UseCases.Key<TraceRequest, Colony.Trace>("construction.previewTrace")
    val PLACE_TRACE = UseCases.Command<TraceRequest, List<Long>>("construction.placeTrace")
    val SET_DOOR_OPEN = UseCases.Command<DoorRequest, Boolean>("construction.setDoorOpen")
    val SET_DISMANTLING = UseCases.Command<DismantlingRequest, Boolean>("construction.setDismantling")
    val SET_WORKPLACE_SLOTS = UseCases.Command<WorkplaceSlots, Boolean>("construction.setWorkplaceSlots")
    val BLOCKAGE = UseCases.Key<ClearanceRequest, String>("construction.blockage")
    val SALVAGE = UseCases.Key<SalvageRequest, Map<Resource, Int>>("construction.salvage")

    fun register(useCases: UseCases) {
        useCases.register(PREVIEW) { it.world.colony().preview(it.type, it.origin, it.rotation) }
        useCases.register(PLACE) { it.world.colony().place(it.type, it.origin, it.rotation) }
        useCases.register(PREVIEW_ROOM) { it.world.colony().previewRoom(it.room, it.door) }
        useCases.register(PLACE_ROOM) {
            it.world.colony().placeRoom(it.room, requireNotNull(it.door))
        }
        useCases.register(ASSIGN_BED_OWNER) {
            it.world.colony().assignBedOwner(it.bedId, it.ownerId)
        }
        useCases.register(ROOM_SIZE) { it.world.colony().roomSize(it.cell) }
        useCases.register(CANCEL) { it.world.colony().cancel(it.buildingId) }
        useCases.register(NEEDS_CLEARING) { it.world.colony().siteNeedsClearing(it.buildingId) }
        useCases.register(PREVIEW_TRACE) {
            it.world.colony().previewTrace(it.type, it.from, it.to, it.shape)
        }
        useCases.register(PLACE_TRACE) {
            it.world.colony().placeTrace(it.type, it.from, it.to, it.shape)
        }
        useCases.register(SET_DOOR_OPEN) { it.world.colony().setDoorOpen(it.buildingId, it.open) }
        useCases.register(SET_WORKPLACE_SLOTS) { it.world.colony().setWorkplaceSlots(it.buildingId, it.slots) }
        useCases.register(SET_DISMANTLING) {
            val colony = it.world.colony()
            if (it.designated) colony.designateDismantling(it.buildingId)
            else colony.cancelDismantling(it.buildingId)
        }
        useCases.register(BLOCKAGE) { it.world.colony().siteBlockage(it.buildingId) }
        useCases.register(SALVAGE) { it.world.colony().salvageMaterials(it.buildingId) }
    }
}
