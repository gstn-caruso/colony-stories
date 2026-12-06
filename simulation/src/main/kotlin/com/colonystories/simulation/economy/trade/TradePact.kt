package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.map.Cell
import java.util.Set.copyOf as immutableSet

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
    val embargoRelief: Boolean = false,
    val removedPost: Cell? = null,
    val loadingCrew: Set<Long> = emptySet(),
) {
    init {
        require(stagedId >= 0 && (hasStagedStack() || stagedId == 0L))
        require(incomingId >= 0 && (hasIncomingStack() || incomingId == 0L))
        require(postId > 0 && stagedRations in 0..terms.rations && reserve >= 0 &&
            terms.wood <= partner.woodCapacity && terms.rations <= TradePartner.RATION_CAPACITY &&
            (!embargoRelief || (partner == TradePartner.VALLE_DEL_SAUCE && terms == partner.terms)) &&
            (removedPost == null || arrivalTick != null)
        ) { "Envío comercial inválido" }
        require(
            (arrivalTick == null || stagedRations == terms.rations) &&
                (arrivalTick == null || arrivalTick > terms.travelTicks) &&
                (!received || arrivalTick != null)
        ) { "Llegada comercial inválida" }
        require(loadingCrew.isEmpty() ||
            (partner == TradePartner.PASO_DEL_JUNCO && arrivalTick == null &&
                loadingCrew.size <= stagedRations && loadingCrew.all { it > 0 })
        ) { "Dotación de carga inválida" }
    }

    fun hasStagedStack(): Boolean = stagedRations > 0 && arrivalTick == null
    fun hasIncomingStack(): Boolean = arrivalTick != null && !received

    internal fun needsStackIds(): Boolean =
        (hasStagedStack() && stagedId == 0L) || (hasIncomingStack() && incomingId == 0L)

    internal fun identifyStacks(allocate: () -> Long): TradePact = copy(
        stagedId = if (hasStagedStack() && stagedId == 0L) allocate() else stagedId,
        incomingId = if (hasIncomingStack() && incomingId == 0L) allocate() else incomingId,
    )

    internal fun stage(units: Int, stackId: Long, workerId: Long): TradePact {
        val crew = if (partner == TradePartner.PASO_DEL_JUNCO && workerId !in loadingCrew)
            immutableSet(loadingCrew + workerId)
        else loadingCrew
        return copy(
            stagedRations = stagedRations + units,
            stagedId = if (stagedRations == 0) stackId else stagedId,
            loadingCrew = crew,
        )
    }

    internal fun dispatch(tick: Long, stackId: Long): TradePact =
        copy(arrivalTick = Math.addExact(tick, terms.travelTicks), stagedId = 0, incomingId = stackId, loadingCrew = emptySet())
}
