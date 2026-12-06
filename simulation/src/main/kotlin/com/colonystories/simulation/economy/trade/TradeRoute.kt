package com.colonystories.simulation.economy.trade

data class TradeRoute(val partner: TradePartner, val completedShipments: Long = 0) {
    init {
        require(completedShipments >= 0) { "Cantidad de entregas inválida" }
    }

    val readyForLargeShipments: Boolean get() = completedShipments >= DELIVERIES_FOR_LARGE_SHIPMENTS

    internal fun withDelivery(): TradeRoute = copy(completedShipments = completedShipments + 1)

    companion object {
        const val DELIVERIES_FOR_LARGE_SHIPMENTS = 2L
    }
}

enum class TradeLoad {
    SMALL, STANDARD, LARGE;

    fun terms(partner: TradePartner, inventory: NeighborInventory): TradeTerms {
        val basic = partner.terms
        return when (this) {
            SMALL -> {
                val rationSpace = TradePartner.RATION_CAPACITY - inventory.rations
                val units = minOf(4, inventory.wood, rationSpace).coerceAtLeast(1)
                basic.copy(rations = units, wood = units)
            }
            STANDARD -> basic
            LARGE -> basic.copy(rations = basic.rations + 2, wood = basic.wood + 2)
        }
    }
}
