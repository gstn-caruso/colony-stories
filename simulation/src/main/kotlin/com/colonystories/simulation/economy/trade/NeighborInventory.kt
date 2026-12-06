package com.colonystories.simulation.economy.trade

/** Existencias disponibles para comerciar con la colonia. */
data class NeighborInventory(val wood: Int, val rations: Int) {
    init {
        require(wood >= 0 && rations in 0..TradePartner.RATION_CAPACITY) {
            "Existencias comerciales inválidas"
        }
    }

    fun hasWoodFor(terms: TradeTerms): Boolean = wood >= terms.wood
    fun hasRoomFor(terms: TradeTerms): Boolean = TradePartner.RATION_CAPACITY - rations >= terms.rations

    internal fun dispatch(terms: TradeTerms): NeighborInventory = copy(wood = wood - terms.wood)

    internal fun receive(terms: TradeTerms): NeighborInventory = copy(rations = rations + terms.rations)

    internal fun finishDay(partner: TradePartner): NeighborInventory {
        val produced = minOf(2, rations, partner.woodCapacity - wood)
        return copy(wood = wood + produced, rations = rations - produced)
    }

    companion object {
        fun fromLegacySave(trade: TradePact?, tick: Long): NeighborInventory {
            val initial = TradePartner.VALLE_DEL_SAUCE.initialInventory
            val arrival = trade?.arrivalTick
            if (arrival == null || trade.received) return initial
            val dispatched = initial.dispatch(trade.terms)
            return if (tick >= arrival) dispatched.receive(trade.terms) else dispatched
        }
    }
}
