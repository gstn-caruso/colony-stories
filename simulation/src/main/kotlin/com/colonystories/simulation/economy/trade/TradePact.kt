package com.colonystories.simulation.economy.trade

data class TradePact(
    val postId: Long,
    val stagedRations: Int = 0,
    val arrivalTick: Long? = null,
    val received: Boolean = false,
    val reserve: Int = 0,
    val stagedId: Long = 0,
    val incomingId: Long = 0,
    val partner: TradePartner = TradePartner.VALLE_DEL_SAUCE,
    val terms: TradeTerms = partner.terms,
) {
    init {
        require(stagedId >= 0 && (hasStagedStack() || stagedId == 0L))
        require(incomingId >= 0 && (hasIncomingStack() || incomingId == 0L))
        require(postId > 0 && stagedRations in 0..terms.rations && reserve >= 0 &&
            terms.wood <= partner.woodCapacity && terms.rations <= TradePartner.RATION_CAPACITY
        ) { "Envío comercial inválido" }
        require(
            (arrivalTick == null || stagedRations == terms.rations) &&
                (arrivalTick == null || arrivalTick > terms.travelTicks) &&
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
        copy(arrivalTick = Math.addExact(tick, terms.travelTicks), stagedId = 0, incomingId = stackId)
}
