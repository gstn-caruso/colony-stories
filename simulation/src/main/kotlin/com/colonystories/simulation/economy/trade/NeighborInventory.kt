package com.colonystories.simulation.economy.trade

/** Existencias de Valle del Sauce, disponibles para comerciar con la colonia. */
data class NeighborInventory(val wood: Int, val rations: Int) {
    init {
        require(wood in 0..WOOD_CAPACITY && rations in 0..RATION_CAPACITY) {
            "Existencias de Valle del Sauce fuera de capacidad"
        }
    }

    val hasWoodForTrade: Boolean get() = wood >= TradePact.WOOD
    val hasRoomForRations: Boolean get() = RATION_CAPACITY - rations >= TradePact.RATIONS

    internal fun dispatch(): NeighborInventory = copy(wood = wood - TradePact.WOOD)

    internal fun receive(): NeighborInventory = copy(rations = rations + TradePact.RATIONS)

    internal fun finishDay(): NeighborInventory {
        val produced = minOf(2, rations, WOOD_CAPACITY - wood)
        return copy(wood = wood + produced, rations = rations - produced)
    }

    companion object {
        const val WOOD_CAPACITY = 16
        const val RATION_CAPACITY = 12
        val INITIAL = NeighborInventory(WOOD_CAPACITY, 0)

        fun fromLegacySave(trade: TradePact?, tick: Long): NeighborInventory {
            val arrival = trade?.arrivalTick
            if (arrival == null || trade.received) return INITIAL
            val dispatched = INITIAL.dispatch()
            return if (tick >= arrival) dispatched.receive() else dispatched
        }
    }
}
