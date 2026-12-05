package com.colonystories.simulation

import com.colonystories.simulation.HenSnapshot.Instinct
import com.colonystories.simulation.HenSnapshot.Reason
import com.colonystories.simulation.WorldCalendar.Day
import java.util.TreeMap

/** Owns the hens' decisions and uses the same weighted routes and walking as the colonists. */
internal class Flock(
    private val width: Int,
    private val height: Int,
    state: ColonySnapshot,
    private val movementTicks: (Cell) -> Int,
    private val forageCapacity: (Cell) -> Int,
    private val homeLayout: (Long) -> BuildingType.Layout?,
    private val nestHasSpace: (Cell) -> Boolean,
    private val depositEgg: (Cell) -> Boolean,
) {
    data class Danger(val reason: Reason, val cells: List<Cell>) {
        fun distanceFrom(cell: Cell): Int = cells.minOf(cell::distanceTo)
    }

    private class Hen(snapshot: HenSnapshot) {
        var state = snapshot.copy(navigation = null)
        val navigator = Navigator(snapshot.navigation)
    }

    private val hens = TreeMap<Long, Hen>().apply {
        state.hens.forEach { put(it.id, Hen(it)) }
    }
    private val consumed = TreeMap(state.forageConsumed)
    private var routeCosts: Routes.Costs? = null

    fun snapshots(): List<HenSnapshot> =
        hens.values.map { it.state.copy(navigation = it.navigator.snapshot()) }

    fun consumedForage(): Map<Cell, Int> = consumed

    fun isEmpty(): Boolean = hens.isEmpty()

    fun forageAt(cell: Cell): Int =
        (forageCapacity(cell) - consumed.getOrDefault(cell, 0)).coerceAtLeast(0)

    fun anyAt(predicate: (Cell) -> Boolean): Boolean =
        hens.values.any { predicate(it.state.position) }

    fun accessChanged() {
        routeCosts = null
        for (hen in hens.values) {
            hen.navigator.clear()
            hen.state = hen.state.copy(destination = null, retryTicks = 0)
        }
    }

    fun house(id: Long, layout: BuildingType.Layout, reserveIds: (Int) -> Long) {
        val approach = checkNotNull(layout.approach)
        val available =
            hens.values.asSequence()
                .filter {
                    it.state.homeId == null &&
                        movementTicks(approach) > 0 &&
                        routesFrom(it.state.position).distance(approach) >= 0
                }
                .take(HenSnapshot.HENS_PER_COOP)
                .toList()
        for (hen in available) {
            hen.navigator.clear()
            hen.state = hen.state.copy(homeId = id, destination = null, retryTicks = 0)
        }
        val missing = HenSnapshot.HENS_PER_COOP - available.size
        if (missing == 0) return
        val firstId = reserveIds(missing)
        repeat(missing) { index ->
            val idForHen = firstId + index
            hens[idForHen] = Hen(HenSnapshot(idForHen, layout.inside[available.size + index], id))
        }
    }

    fun loseHome(id: Long) {
        for (hen in hens.values) {
            if (hen.state.homeId != id) continue
            hen.navigator.clear()
            hen.state = hen.state.copy(homeId = null, destination = null, retryTicks = 0)
        }
    }

    fun finishDay(day: Day) {
        val cells = consumed.entries.iterator()
        while (cells.hasNext()) {
            val entry = cells.next()
            if (forageCapacity(entry.key) == 0) continue
            if (entry.value == 1) cells.remove() else entry.setValue(entry.value - 1)
        }
        for (hen in hens.values) {
            val state = hen.state
            hen.state = state.copy(
                eatenToday = 0,
                layingProgress =
                    (state.layingProgress + layingGain(day, state.eatenToday))
                        .coerceAtMost(HenSnapshot.EGG_PROGRESS),
            )
        }
    }

    fun tick(
        tick: Long,
        daylight: Boolean,
        dangers: List<Danger>,
        closingFootprints: List<List<Cell>>,
        useDoor: (Cell) -> Unit,
    ) {
        for (hen in hens.values) {
            val before = hen.state
            val needs = before.copy(
                hunger = (before.hunger + if (tick % 2 == 0L) 1 else 0).coerceAtMost(100),
                fatigue = (before.fatigue + if (daylight) 1 else 0).coerceAtMost(100),
                retryTicks = (before.retryTicks - 1).coerceAtLeast(0),
            )
            val plan = decide(needs, tick, daylight, dangers, closingFootprints)
            if (plan.destination != before.destination || plan.instinct != before.instinct) {
                hen.navigator.clear()
            }
            hen.state = advance(hen.navigator, plan, useDoor)
        }
    }

    private fun decide(
        state: HenSnapshot,
        tick: Long,
        daylight: Boolean,
        dangers: List<Danger>,
        closingFootprints: List<List<Cell>>,
    ): HenSnapshot {
        val home = state.homeId?.let(homeLayout)
        val position = state.position
        val access by lazy { routesFrom(position) }
        val nearby = dangers.filter { it.distanceFrom(position) <= PERCEPTION }
        val closing = closingFootprints.firstOrNull { position in it }.orEmpty()
        if (nearby.isNotEmpty() || closing.isNotEmpty()) {
            return flee(state, home, nearby, closing) { access }
        }
        if (state.instinct == Instinct.FLEE && state.destination != null && state.destination != position) {
            return state
        }

        var retry = state.retryTicks
        var blockedReason = Reason.IDLE
        val wantsFood = state.hunger >= if (daylight) FORAGE_HUNGER else NIGHT_HUNGER
        if (wantsFood) {
            val previous = state.destination.takeIf { state.instinct == Instinct.FORAGE }
            if (previous != null && forageAt(previous) > 0) {
                return state.act(Instinct.FORAGE, Reason.HUNGRY, previous)
            }
            if (state.retryTicks == 0) {
                val food = reachableCells(access).filter { forageAt(it) > 0 }
                    .minWithOrNull(compareBy<Cell>(access::distance).thenBy { it })
                if (food != null) return state.act(Instinct.FORAGE, Reason.HUNGRY, food)
                retry = HenSnapshot.RETRY_TICKS
            }
            blockedReason = Reason.NO_FORAGE
        }

        val resting = state.instinct == Instinct.REST && position == state.destination
        if (!daylight || state.fatigue >= TIRED || (resting && state.fatigue > RESTED)) {
            // Use a separate roost cell so settling in the coop does not itself lay an egg.
            val roost = home?.inside?.last()
            val previous = state.destination.takeIf { state.instinct == Instinct.REST }
            if (previous == roost && previous != null) {
                return state.act(Instinct.REST, if (daylight) Reason.TIRED else Reason.NIGHT, roost, retry)
            }
            val shelter =
                if (roost != null && (previous == null || state.retryTicks == 0) &&
                    access.distance(roost) >= 0
                ) roost else null
            val reason = when {
                daylight -> Reason.TIRED
                shelter != null -> Reason.NIGHT
                else -> Reason.NIGHT_OUTSIDE
            }
            val restCell = shelter ?: previous ?: position.takeIf { movementTicks(it) > 0 }
                ?: reachableCells(access).firstOrNull()
            if (shelter == null && state.retryTicks == 0) retry = HenSnapshot.RETRY_TICKS
            return state.act(Instinct.REST, reason, restCell, retry)
        }

        val nest = home?.inside?.first()
        if (state.eggReady && nest != null) {
            if (nestHasSpace(nest)) {
                if (state.instinct == Instinct.NEST && state.destination == nest) {
                    return state.act(Instinct.NEST, Reason.EGG_READY, nest)
                }
                if (state.retryTicks == 0 && access.distance(nest) >= 0) {
                    return state.act(Instinct.NEST, Reason.EGG_READY, nest)
                }
            }
            retry = if (retry == 0) HenSnapshot.RETRY_TICKS else retry
            blockedReason = Reason.NO_NEST
        }

        if (state.instinct == Instinct.WANDER && state.destination != position &&
            state.destination != null
        ) {
            return state.act(Instinct.WANDER, Reason.EXPLORING, state.destination, retry)
        }
        if (blockedReason == Reason.IDLE && (tick % WANDER_INTERVAL + state.id % WANDER_INTERVAL) %
            WANDER_INTERVAL == 0L
        ) {
            val candidates = position.neighbors().filter {
                movementTicks(it) > 0 && (home?.approach?.distanceTo(it) ?: 0) <= ROAM_RADIUS
            }
            if (candidates.isNotEmpty()) {
                val index = ((tick / WANDER_INTERVAL + state.id % candidates.size) %
                    candidates.size).toInt()
                return state.act(Instinct.WANDER, Reason.EXPLORING, candidates[index], retry)
            }
        }
        return state.act(Instinct.WAIT, blockedReason, null, retry)
    }

    private fun flee(
        state: HenSnapshot,
        home: BuildingType.Layout?,
        dangers: List<Danger>,
        closing: List<Cell>,
        findRoutes: () -> Routes,
    ): HenSnapshot {
        val reason = dangers.firstOrNull()?.reason ?: Reason.CONSTRUCTION
        val shelter = home?.takeIf { layout ->
            dangers.none { danger -> danger.cells.any(layout.footprint::contains) }
        }?.inside?.first()?.takeUnless { it in closing }
        fun safe(cell: Cell): Boolean =
            cell !in closing && (cell == shelter || dangers.all { it.distanceFrom(cell) > PERCEPTION })

        val previous = state.destination.takeIf { state.instinct == Instinct.FLEE }
        if (previous != null && safe(previous)) return state.act(Instinct.FLEE, reason, previous)
        if (previous != null && state.retryTicks > 0 && previous !in closing) {
            return state.act(Instinct.FLEE, reason, previous, state.retryTicks)
        }

        val access = findRoutes()
        if (access.distance(shelter) >= 0) return state.act(Instinct.FLEE, reason, shelter)
        val candidates = reachableCells(access).filter { it !in closing }
        val nearest = compareBy<Cell>(access::distance).thenBy { it }
        val refuge = candidates.filter(::safe).minWithOrNull(nearest)
        if (refuge != null) return state.act(Instinct.FLEE, reason, refuge)
        val farthest = if (dangers.isEmpty()) null else candidates.minWithOrNull(
            compareByDescending<Cell> { cell -> dangers.minOf { it.distanceFrom(cell) } }
                .then(nearest)
        )
        return state.act(Instinct.FLEE, reason, farthest, HenSnapshot.RETRY_TICKS)
    }

    private fun advance(navigator: Navigator, plan: HenSnapshot, useDoor: (Cell) -> Unit): HenSnapshot {
        val destination = plan.destination ?: return plan
        var state = plan
        if (state.position != destination) {
            when (navigator.find(state.position, destination, entryTicks(state.position))) {
                Navigator.Result.PENDING -> return state
                Navigator.Result.UNREACHABLE -> return state.copy(
                    destination = null, retryTicks = HenSnapshot.RETRY_TICKS,
                )
                Navigator.Result.FOUND -> {
                    val step = checkNotNull(navigator.nextStep())
                    useDoor(step)
                    val position = navigator.walk(movementTicks(step)) ?: return state
                    state = state.copy(position = position)
                }
            }
            if (state.position != destination) return state
        }
        return when (state.instinct) {
            Instinct.FORAGE ->
                if (forageAt(destination) == 0) state
                else {
                    consumed.merge(destination, 1, Int::plus)
                    state.copy(hunger = (state.hunger - PORTION_HUNGER).coerceAtLeast(0),
                        eatenToday = state.eatenToday + 1)
                }
            Instinct.REST -> state.copy(fatigue = (state.fatigue - REST_RECOVERY).coerceAtLeast(0))
            Instinct.NEST -> if (depositEgg(destination)) state.copy(layingProgress = 0) else state
            else -> state
        }
    }

    private fun HenSnapshot.act(
        instinct: Instinct, reason: Reason, destination: Cell?, retry: Int = 0,
    ): HenSnapshot = copy(instinct = instinct, reason = reason, destination = destination, retryTicks = retry)

    private fun entryTicks(start: Cell): (Cell) -> Int = { cell ->
        val ticks = movementTicks(cell)
        if (cell == start && ticks < 0) 1 else ticks
    }

    private fun routesFrom(start: Cell): Routes {
        val costs = routeCosts ?: Routes.Costs(width, height, movementTicks).also { routeCosts = it }
        return Routes(costs, start, allowBlockedStart = true)
    }

    private fun reachableCells(access: Routes): Sequence<Cell> =
        (0 until height).asSequence().flatMap { y ->
            (0 until width).asSequence().map { x -> Cell(x, y) }
        }.filter { movementTicks(it) > 0 && access.distance(it) >= 0 }

    companion object {
        private const val PERCEPTION = 4
        private const val FORAGE_HUNGER = 26
        private const val NIGHT_HUNGER = 90
        private const val PORTION_HUNGER = 22
        private const val TIRED = 76
        private const val RESTED = 24
        private const val REST_RECOVERY = 5
        private const val WANDER_INTERVAL = 9L
        private const val ROAM_RADIUS = 7

        internal fun layingGain(day: Day, eaten: Int): Int {
            if (eaten == 0 || day.low < -4 || day.high > 34) return 0
            val light = day.daylightMinutes()
            val lightGain = when {
                light >= 810 -> 4
                light >= 720 -> 2
                light >= 690 -> 1
                else -> 0
            }
            val temperatureGain = if (day.meanTemperature() in 10..26) 4 else 1
            return minOf(lightGain, temperatureGain, eaten)
        }
    }
}
