package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.construction.ColonyBuildings
import com.colonystories.simulation.economy.trade.TradeConflict.Event.Kind
import com.colonystories.simulation.economy.trade.TradeConflict.Soldier
import com.colonystories.simulation.economy.trade.TradeConflict.Tension
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.Routes
import com.colonystories.simulation.world.WorldCalendar
import java.util.List.copyOf as immutableList

internal class ColonyRaid(
    private val width: Int,
    private val height: Int,
    private val passable: (Cell) -> Boolean,
    private val buildings: ColonyBuildings,
) {
    private var costs: Routes.Costs? = null

    fun accessChanged(conflict: TradeConflict): TradeConflict {
        costs = null
        val raid = conflict.raid ?: return conflict
        if (raid.soldiers.none { it.route != null }) return conflict
        return conflict.copy(raid = raid.copy(soldiers = immutableList(raid.soldiers.map { it.copy(route = null) })))
    }

    fun advance(
        conflict: TradeConflict,
        tick: Long,
        allocateId: () -> Long,
        intercept: (TradeConflict.Raid, Long) -> Boolean,
    ): TradeConflict {
        val raid = conflict.raid ?: return conflict
        val post = buildings[raid.postId] ?: return end(conflict, tick, Kind.POST_REMOVED)
        if (post.condition == 0) return end(conflict, tick, Kind.POST_DISABLED)
        if (raid.endsAt?.let { tick >= it } == true) {
            return end(conflict, tick, if (raid.blocked) Kind.ACCESS_BLOCKED else Kind.TROOPS_WITHDREW)
        }
        if (tick < raid.entersAt) return conflict

        val stands = post.origin.neighbors().filter(passable)
        val entered = raid.enteredAt == null
        val soldiers = if (entered) {
            val border = borderCells().filter(passable)
                .sortedWith(compareBy({ it.distanceTo(post.origin) }, { it }))
                .take(2).toList()
            if (border.isEmpty()) {
                return if (tick < raid.entersAt + RAID_DURATION) conflict else end(conflict, tick, Kind.ACCESS_BLOCKED)
            }
            border.map { Soldier(allocateId(), it) }
        } else raid.soldiers

        var hits = 0
        val updated = soldiers.mapNotNull { soldier ->
            val next = if (entered) soldier else march(soldier, stands)
            if (next.position !in stands) next.copy(nextStrikeAt = null)
            else {
                val strikeAt = next.nextStrikeAt ?: (tick + STRIKE_TICKS)
                if (tick < strikeAt) next.copy(nextStrikeAt = strikeAt)
                else if (intercept(raid, STRIKE_TICKS)) {
                    val interceptions = next.interceptions + 1
                    if (interceptions == TradeConflict.INTERCEPTIONS_TO_RETREAT) null
                    else next.copy(nextStrikeAt = tick + STRIKE_TICKS, interceptions = interceptions)
                } else {
                    hits++
                    next.copy(nextStrikeAt = tick + STRIKE_TICKS)
                }
            }
        }
        if (updated.isEmpty()) return end(conflict, tick, Kind.MILITARY_VICTORY)
        val active = raid.copy(
            enteredAt = raid.enteredAt ?: tick,
            endsAt = raid.endsAt ?: (tick + RAID_DURATION),
            soldiers = immutableList(updated),
        )
        var result = conflict.copy(raid = active)
        if (entered) result = result.record(tick, Kind.TROOPS_ENTERED)
        if (hits > 0) {
            val strikeDamage = ColonySnapshot.FULL_CONDITION * conflict.strikeDamagePercent / 100
            val damaged = post.wear(hits * strikeDamage)
            buildings.update(damaged)
            if (damaged.condition == 0) return end(result, tick, Kind.POST_DISABLED)
        }
        return result
    }

    private fun march(soldier: Soldier, stands: List<Cell>): Soldier {
        if (soldier.position in stands) return soldier.copy(route = emptyList())
        val route = soldier.route ?: route(soldier.position, stands)
        val next = route.firstOrNull() ?: return soldier.copy(route = route)
        return soldier.copy(position = next, route = immutableList(route.drop(1)))
    }

    private fun route(start: Cell, stands: List<Cell>): List<Cell> {
        if (stands.isEmpty()) return emptyList()
        val currentCosts = costs ?: Routes.Costs(width, height) { if (passable(it)) 1 else -1 }.also { costs = it }
        val routes = Routes(currentCosts, start, allowBlockedStart = true, trackPath = true)
        val target = stands.filter { routes.distance(it) >= 0 }.minByOrNull(routes::distance) ?: return emptyList()
        return checkNotNull(routes.pathTo(target))
    }

    private fun borderCells(): Sequence<Cell> = sequence {
        for (x in 0 until width) {
            yield(Cell(x, 0))
            if (height > 1) yield(Cell(x, height - 1))
        }
        for (y in 1 until height - 1) {
            yield(Cell(0, y))
            if (width > 1) yield(Cell(width - 1, y))
        }
    }

    private fun end(conflict: TradeConflict, tick: Long, kind: Kind): TradeConflict =
        conflict.copy(
            raid = null,
            tension = Tension.PROTEST,
            coolsAt = conflict.coolsAt?.takeIf { it > tick } ?: (tick + TradeConflict.QUIET_TICKS),
        ).record(tick, kind)

    private companion object {
        const val RAID_DURATION = 2L * WorldCalendar.TICKS_PER_DAY
        const val STRIKE_TICKS = 12L
    }
}
