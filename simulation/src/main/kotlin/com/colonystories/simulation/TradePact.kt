package com.colonystories.simulation

data class TradePact(
    val postId: Long,
    val stagedRations: Int = 0,
    val arrivalTick: Long? = null,
    val received: Boolean = false,
    val reserve: Int = 0,
) {
    init {
        require(postId > 0 && stagedRations in 0..RATIONS && reserve >= 0) { "Envío comercial inválido" }
        require(
            (arrivalTick == null || stagedRations == RATIONS) &&
                (arrivalTick == null || arrivalTick > TRAVEL_TICKS) &&
                (!received || arrivalTick != null)
        ) { "Llegada comercial inválida" }
    }

    internal fun stage(units: Int): TradePact = copy(stagedRations = stagedRations + units)

    internal fun dispatch(tick: Long): TradePact = copy(arrivalTick = Math.addExact(tick, TRAVEL_TICKS))

    companion object {
        const val NEIGHBOR = "Valle del Sauce"
        const val RATIONS = 6
        const val WOOD = 8
        const val TRAVEL_TICKS = WorldCalendar.TICKS_PER_DAY.toLong()
    }
}
