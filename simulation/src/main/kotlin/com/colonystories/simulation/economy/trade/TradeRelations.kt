package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.world.WorldCalendar

data class TradeRelations(
    val valleyInventory: NeighborInventory = VALLE_DEL_SAUCE.initialInventory,
    val juncoInventory: NeighborInventory = PASO_DEL_JUNCO.initialInventory,
    val valleyDispatched: Boolean = false,
    val embargo: TradeEmbargo? = null,
) {
    init {
        require(valleyInventory.wood <= VALLE_DEL_SAUCE.woodCapacity &&
            juncoInventory.wood <= PASO_DEL_JUNCO.woodCapacity && (embargo == null || valleyDispatched)
        ) { "Relaciones comerciales inválidas" }
    }

    fun inventory(partner: TradePartner): NeighborInventory = when (partner) {
        VALLE_DEL_SAUCE -> valleyInventory
        PASO_DEL_JUNCO -> juncoInventory
    }

    internal fun withInventory(partner: TradePartner, inventory: NeighborInventory): TradeRelations =
        when (partner) {
            VALLE_DEL_SAUCE -> copy(valleyInventory = inventory)
            PASO_DEL_JUNCO -> copy(juncoInventory = inventory)
        }
}

data class TradeEmbargo(
    val startedAt: Long,
    val reopensAt: Long = Math.addExact(startedAt, 10L * WorldCalendar.TICKS_PER_DAY),
    val outcome: Outcome? = null,
    val reopened: Boolean = false,
) {
    enum class Response { LOCAL_CONSTRUCTION, JUNCO_DELIVERY, WAITED }

    data class Outcome(val tick: Long, val response: Response, val building: BuildingType? = null) {
        init {
            require((response == Response.LOCAL_CONSTRUCTION) == (building != null)) {
                "Obra del embargo inválida"
            }
        }
    }

    init {
        require(startedAt >= 0 && reopensAt > startedAt && (!reopened || outcome != null)) { "Embargo inválido" }
        if (outcome != null) {
            val validTick = if (outcome.response == Response.WAITED) reopened && outcome.tick == reopensAt
                else outcome.tick in startedAt until reopensAt
            require(validTick) { "Desenlace del embargo fuera de plazo" }
        }
    }

    internal fun awaitingResponse(tick: Long): Boolean =
        outcome == null && tick < reopensAt
}
