package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.world.WorldCalendar

enum class TradePartner(val label: String, val woodCapacity: Int, val terms: TradeTerms) {
    VALLE_DEL_SAUCE("Valle del Sauce", 16, TradeTerms(6, 8, WorldCalendar.TICKS_PER_DAY.toLong())),
    PASO_DEL_JUNCO("Paso del Junco", 12, TradeTerms(4, 6, 2L * WorldCalendar.TICKS_PER_DAY)),
    ;

    val initialInventory: NeighborInventory get() = NeighborInventory(woodCapacity, 0)

    companion object {
        const val RATION_CAPACITY = 12
    }
}

data class TradeTerms(val rations: Int, val wood: Int, val travelTicks: Long) {
    init {
        require(rations > 0 && wood > 0 && travelTicks > 0) { "Condiciones de trueque inválidas" }
    }
}
