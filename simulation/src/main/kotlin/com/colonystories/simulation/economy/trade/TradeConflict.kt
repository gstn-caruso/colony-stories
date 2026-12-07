package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldCalendar
import java.util.List.copyOf as immutableList

data class TradeConflict(
    val tension: Tension = Tension.CALM,
    val coolsAt: Long? = null,
    val juncoSuspendedUntil: Long? = null,
    val reliefPostId: Long? = null,
    val valleyOfferedRelief: Boolean = false,
    val raid: Raid? = null,
    val history: List<Event> = emptyList(),
    val juncoDispatches: Long = 0,
) {
    enum class Tension { CALM, PROTEST, WARNING, MOBILIZED }

    init {
        require(juncoDispatches >= 0) { "Antecedentes comerciales inválidos" }
    }

    val nextJuncoDispatchTension: Tension get() = when (juncoDispatches) {
        0L -> Tension.PROTEST
        1L -> Tension.WARNING
        else -> Tension.MOBILIZED
    }

    val strikeDamagePercent: Int get() = (juncoDispatches - 3).coerceIn(0L, 5L).toInt() + 5

    val nextDispatchDamagePercent: Int get() = (juncoDispatches - 2).coerceIn(0L, 5L).toInt() + 5

    data class Raid(
        val postId: Long,
        val mobilizedAt: Long,
        val entersAt: Long = mobilizedAt + WorldCalendar.TICKS_PER_DAY,
        val enteredAt: Long? = null,
        val endsAt: Long? = null,
        val soldiers: List<Soldier> = emptyList(),
        val proximityDamaged: Set<Long> = emptySet(),
    ) {
        val blocked: Boolean get() = soldiers.isNotEmpty() && soldiers.all { !it.attacking && it.route?.isEmpty() == true }

        init {
            require(postId > 0 && mobilizedAt > 0 && entersAt > mobilizedAt)
            require(
                if (enteredAt == null) endsAt == null && soldiers.isEmpty() && proximityDamaged.isEmpty()
                else enteredAt >= entersAt && endsAt != null && endsAt > enteredAt && soldiers.size in 1..2,
            ) { "Plazo o dotación de la incursión inválidos" }
            require(proximityDamaged.all { it > 0 }) { "Edificio dañado inválido" }
        }
    }

    data class Soldier(
        val id: Long,
        val position: Cell,
        val route: List<Cell>? = null,
        val nextStrikeAt: Long? = null,
        val interceptions: Int = 0,
    ) {
        init { require(interceptions in 0 until INTERCEPTIONS_TO_RETREAT) }

        val attacking: Boolean get() = nextStrikeAt != null
    }

    data class Event(val tick: Long, val kind: Kind) {
        enum class Kind {
            RELIEF_REQUESTED, RELIEF_OFFERED, PROTEST, WARNING, MOBILIZED, TROOPS_ENTERED,
            AGREEMENT, POST_DISABLED, POST_REMOVED, TROOPS_WITHDREW, DISPATCH_DURING_RAID, MILITARY_VICTORY, ACCESS_BLOCKED,
        }
    }

    internal fun record(tick: Long, kind: Event.Kind): TradeConflict =
        copy(history = immutableList(history.takeLast(HISTORY_LIMIT - 1) + Event(tick, kind)))

    companion object {
        const val PROXIMITY_DAMAGE_PERCENT = 10
        internal const val INTERCEPTIONS_TO_RETREAT = 4
        internal const val QUIET_TICKS = 5L * WorldCalendar.TICKS_PER_DAY
        internal const val HISTORY_LIMIT = 32
    }
}
