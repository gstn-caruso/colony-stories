package com.colonystories.simulation.colonists.food

import com.colonystories.simulation.world.WorldCalendar
import java.util.List.copyOf as immutableList
import java.util.Map.copyOf as immutableMap

@ConsistentCopyVisibility
data class ScarcityMemory
private constructor(
    val maximumHungerTicks: List<Long>,
    val sharesReceived: Map<Long, Int>,
    val lastDecision: RationDecision?,
    val generosityAdjustment: Int,
) {
    init {
        require(maximumHungerTicks.size <= HUNGER_MEMORY_LIMIT) { "Demasiados recuerdos de hambre" }
        require(generosityAdjustment in -2..3) { "Ajuste de entrega inválido" }
        var previous = -1L
        for (tick in maximumHungerTicks) {
            require(tick > previous) { "Recuerdo de hambre fuera de orden" }
            previous = tick
        }
        require(sharesReceived.all { (giver, count) -> giver >= 1 && count >= 1 }) {
            "Experiencia de cesión inválida"
        }
    }

    fun sharingBonus(): Int = minOf(2, sharesReceived.values.sumOf(Int::toLong) / 2).toInt()

    fun reciprocityBonus(otherId: Long): Int = minOf(2, sharesReceived.getOrDefault(otherId, 0))

    fun hungerPenalty(tick: Long): Int =
        maximumHungerTicks
            .asSequence()
            .filter { tick - it < HUNGER_MEMORY_DURATION }
            .take(2)
            .count()

    fun rememberHunger(tick: Long): ScarcityMemory {
        val retained = maximumHungerTicks.takeLast(HUNGER_MEMORY_LIMIT - 1)
        return copy(maximumHungerTicks = immutableList(retained + tick))
    }

    fun receiveShare(giverId: Long): ScarcityMemory {
        val previous = sharesReceived.getOrDefault(giverId, 0)
        val count = minOf(Int.MAX_VALUE.toLong(), previous + 1L).toInt()
        return copy(sharesReceived = immutableMap(sharesReceived + (giverId to count)))
    }

    fun withDecision(decision: RationDecision?): ScarcityMemory = copy(lastDecision = decision)

    fun withGenerosityAdjustment(adjustment: Int): ScarcityMemory =
        if (adjustment == generosityAdjustment) this else copy(generosityAdjustment = adjustment)

    companion object {
        private const val HUNGER_MEMORY_LIMIT = 8
        private const val HUNGER_MEMORY_DURATION = 12 * WorldCalendar.TICKS_PER_DAY
        val EMPTY = ScarcityMemory(emptyList(), emptyMap(), null, 0)

        operator fun invoke(
            maximumHungerTicks: List<Long>,
            sharesReceived: Map<Long, Int>,
            lastDecision: RationDecision?,
            generosityAdjustment: Int = 0,
        ): ScarcityMemory =
            ScarcityMemory(
                immutableList(maximumHungerTicks),
                immutableMap(sharesReceived),
                lastDecision,
                generosityAdjustment,
            )
    }
}
