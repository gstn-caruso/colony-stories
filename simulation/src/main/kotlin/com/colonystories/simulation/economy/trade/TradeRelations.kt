package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.world.WorldCalendar
import java.util.Map.copyOf as immutableMap

data class TradeRelations(
    val valleyInventory: NeighborInventory = VALLE_DEL_SAUCE.initialInventory,
    val juncoInventory: NeighborInventory = PASO_DEL_JUNCO.initialInventory,
    val valleyDispatched: Boolean = false,
    val embargo: TradeEmbargo? = null,
    val conflict: TradeConflict = TradeConflict(),
    val routes: Map<Long, TradeRoute> = emptyMap(),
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

    fun restriction(partner: TradePartner): TradeRestriction? = when (partner) {
        VALLE_DEL_SAUCE -> embargo?.takeUnless { it.reopened }?.let {
            TradeRestriction(TradeRestriction.Reason.VALLEY_EMBARGO, it.reopensAt)
        }
        PASO_DEL_JUNCO -> conflict.juncoSuspendedUntil?.let {
            TradeRestriction(TradeRestriction.Reason.WITHDRAWAL_AGREEMENT, it)
        }
    }

    internal fun withInventory(partner: TradePartner, inventory: NeighborInventory): TradeRelations =
        when (partner) {
            VALLE_DEL_SAUCE -> copy(valleyInventory = inventory)
            PASO_DEL_JUNCO -> copy(juncoInventory = inventory)
        }

    internal fun withRoute(postId: Long, route: TradeRoute): TradeRelations =
        copy(routes = immutableMap(routes + (postId to route)))

    internal fun withoutRoute(postId: Long): TradeRelations =
        if (postId in routes) copy(routes = immutableMap(routes - postId)) else this
}

data class TradeEmbargo(
    val startedAt: Long,
    val reopensAt: Long = Math.addExact(startedAt, 10L * WorldCalendar.TICKS_PER_DAY),
    val outcome: Outcome? = null,
    val reopened: Boolean = false,
    val earlyReopenedAt: Long? = null,
) {
    val actualReopening: Long get() = earlyReopenedAt ?: reopensAt

    enum class Response { LOCAL_CONSTRUCTION, JUNCO_DELIVERY, WAITED }

    data class Outcome(val tick: Long, val response: Response, val building: BuildingType? = null) {
        init {
            require((response == Response.LOCAL_CONSTRUCTION) == (building != null)) {
                "Obra del embargo inválida"
            }
        }
    }

    init {
        require(startedAt >= 0 && reopensAt > startedAt && (!reopened || outcome != null || earlyReopenedAt != null) &&
            (earlyReopenedAt == null || (reopened && earlyReopenedAt in startedAt until reopensAt))
        ) { "Embargo inválido" }
        if (outcome != null) {
            val validTick = if (outcome.response == Response.WAITED) reopened && earlyReopenedAt == null && outcome.tick == reopensAt
                else outcome.tick in startedAt until reopensAt && outcome.tick <= actualReopening
            require(validTick) { "Desenlace del embargo fuera de plazo" }
        }
    }

    internal fun awaitingResponse(tick: Long): Boolean =
        outcome == null && !reopened && tick < reopensAt
}
