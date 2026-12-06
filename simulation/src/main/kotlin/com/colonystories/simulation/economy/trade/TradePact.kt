package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.world.WorldCalendar

data class TradePact(
    val postId: Long,
    val stagedRations: Int = 0,
    val arrivalTick: Long? = null,
    val received: Boolean = false,
    val reserve: Int = 0,
    val stagedId: Long = 0,
    val incomingId: Long = 0,
) {
    init {
        require(stagedId >= 0 && (hasStagedStack() || stagedId == 0L))
        require(incomingId >= 0 && (hasIncomingStack() || incomingId == 0L))
        require(postId > 0 && stagedRations in 0..RATIONS && reserve >= 0) { "Envío comercial inválido" }
        require(
            (arrivalTick == null || stagedRations == RATIONS) &&
                (arrivalTick == null || arrivalTick > TRAVEL_TICKS) &&
                (!received || arrivalTick != null)
        ) { "Llegada comercial inválida" }
    }

    fun hasStagedStack(): Boolean = stagedRations > 0 && arrivalTick == null
    fun hasIncomingStack(): Boolean = arrivalTick != null && !received

    internal fun needsStackIds(): Boolean =
        (hasStagedStack() && stagedId == 0L) || (hasIncomingStack() && incomingId == 0L)

    internal fun identifyStacks(allocate: () -> Long): TradePact = copy(
        stagedId = if (hasStagedStack() && stagedId == 0L) allocate() else stagedId,
        incomingId = if (hasIncomingStack() && incomingId == 0L) allocate() else incomingId,
    )

    internal fun stage(units: Int, stackId: Long): TradePact =
        copy(stagedRations = stagedRations + units, stagedId = if (stagedRations == 0) stackId else stagedId)

    internal fun dispatch(tick: Long, stackId: Long): TradePact =
        copy(arrivalTick = Math.addExact(tick, TRAVEL_TICKS), stagedId = 0, incomingId = stackId)

    companion object {
        const val NEIGHBOR = "Valle del Sauce"
        const val RATIONS = 6
        const val WOOD = 8
        const val TRAVEL_TICKS = WorldCalendar.TICKS_PER_DAY.toLong()
    }
}
