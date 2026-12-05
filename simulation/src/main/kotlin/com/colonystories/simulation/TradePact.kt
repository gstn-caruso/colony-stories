package com.colonystories.simulation

data class TradePact(
    val postId: Long,
    val stagedRations: Int = 0,
    val arrivalTick: Long? = null,
    val received: Boolean = false,
) {
    init {
        require(postId > 0 && stagedRations in 0..RATIONS) { "Envío comercial inválido" }
        require(
            (arrivalTick != null) == (stagedRations == RATIONS) &&
                (arrivalTick == null || arrivalTick > TRAVEL_TICKS) &&
                (!received || arrivalTick != null)
        ) { "Llegada comercial inválida" }
    }

    internal fun stage(units: Int, tick: Long): TradePact {
        val total = stagedRations + units
        val arrival = if (total == RATIONS) Math.addExact(tick, TRAVEL_TICKS) else null
        return copy(stagedRations = total, arrivalTick = arrival)
    }

    companion object {
        const val NEIGHBOR = "Valle del Sauce"
        const val RATIONS = 6
        const val WOOD = 8
        const val TRAVEL_TICKS = WorldCalendar.TICKS_PER_DAY.toLong()
    }
}
