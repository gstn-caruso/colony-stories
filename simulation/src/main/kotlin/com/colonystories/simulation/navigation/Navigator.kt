package com.colonystories.simulation.navigation

import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.NavigationSnapshot.Visit
import java.util.TreeSet

/** A colonist's resumable A* search and the steps still to be walked. */
internal class Navigator(
    state: NavigationSnapshot?,
    private val trailDistances: () -> TrailDistances? = { null },
    private val minimumEntryCost: () -> Int = { 1 },
) {
    enum class Result {
        FOUND,
        PENDING,
        UNREACHABLE,
    }

    private var goal = state?.goal
    private val route = ArrayDeque(state?.route.orEmpty())
    private var search =
        state
            ?.takeIf { it.search.isNotEmpty() }
            ?.let { snapshot ->
                Search(snapshot.goal, trailDistances(), minimumEntryCost()).apply { snapshot.search.forEach(::discover) }
            }
    private var stepProgress = state?.stepProgress ?: 0

    fun snapshot(): NavigationSnapshot? {
        val destination = goal ?: return null
        val visits = search?.visits?.values?.map(Node::visit).orEmpty()
        return NavigationSnapshot(destination, route, visits, stepProgress)
    }

    fun clear() {
        goal = null
        search = null
        route.clear()
        stepProgress = 0
    }

    fun invalidate() {
        if (stepProgress == 0) {
            clear()
        } else {
            // Keep a step already in progress. Its entry cost is checked again before crossing.
            val next = route.first()
            route.clear()
            route.add(next)
        }
    }

    fun invalidateSearch() {
        if (search != null) clear()
    }

    fun doorChanged(door: Cell, opened: Boolean) {
        val active = search
        if (active != null) {
            if (door in active.visits || (opened && door.neighbors().any(active::explored))) clear()
        } else if (opened || door in route) {
            invalidate()
        }
    }

    fun find(start: Cell, destination: Cell, entryCost: (Cell) -> Int): Result {
        if (entryCost(start) < 0 || entryCost(destination) < 0) {
            clear()
            return Result.UNREACHABLE
        }
        if (destination != goal || (route.isNotEmpty() && entryCost(route.first()) < 0)) clear()
        if (route.isNotEmpty()) return Result.FOUND
        val active =
            search
                ?: Search(destination, trailDistances(), minimumEntryCost()).also {
                    goal = destination
                    search = it
                    it.discover(Visit(start, null, 0, false))
                }

        repeat(CELLS_PER_TICK) {
            val current =
                active.frontier.pollFirst()
                    ?: run {
                        clear()
                        return Result.UNREACHABLE
                    }
            if (current.cell == goal) {
                var node = current
                while (true) {
                    val previous = node.previous ?: break
                    route.addFirst(node.cell)
                    node = active.visits.getValue(previous)
                }
                search = null
                return Result.FOUND
            }
            current.explored = true
            active.expand(current, entryCost)
        }
        if (active.frontier.isNotEmpty()) return Result.PENDING
        clear()
        return Result.UNREACHABLE
    }

    fun nextStep(): Cell? = route.firstOrNull()

    data class Step(val arrived: Cell?, val remainingBudget: Int)

    fun walk(entryCost: Int, budget: Int = 1): Step {
        val remainingCost = maxOf(0, entryCost - stepProgress)
        if (remainingCost > budget) {
            stepProgress += budget
            return Step(null, 0)
        }
        val next = route.removeFirst()
        stepProgress = 0
        if (route.isEmpty()) goal = null
        return Step(next, budget - remainingCost)
    }

    private class Search(
        private val goal: Cell,
        private val trails: TrailDistances?,
        private val minimumEntryCost: Int,
    ) {
        private val distanceFromGoalToTrail = trails?.get(goal) ?: 0
        val visits = linkedMapOf<Cell, Node>()
        val frontier =
            TreeSet(
                compareBy<Node> { it.ticks.toLong() + it.remaining.toLong() * minimumEntryCost }
                    .thenByDescending { it.scoreAtMinimumTicks }
                    .thenBy { it.remaining }
                    .thenBy { it.order }
            )

        fun discover(visit: Visit) {
            val remaining = visit.cell.distanceTo(goal)
            // At the lower bound, every step must approach the goal and pay the minimum
            // entry cost. At least these many steps before the first and after the last mark
            // must be unmarked. The two stretches are disjoint on any route that earns marks.
            val extraMarks = if (trails == null) 0 else {
                val beforeFirst = maxOf(0, trails[visit.cell] - 1)
                maxOf(0, remaining - beforeFirst - distanceFromGoalToTrail)
            }
            val node = Node(visit, remaining, visits.size, extraMarks, trails?.markedCount ?: 0)
            visits[node.cell] = node
            if (!node.explored) frontier.add(node)
        }

        fun explored(cell: Cell): Boolean = visits[cell]?.explored == true

        fun expand(current: Node, entryCost: (Cell) -> Int) {
            for (neighbor in current.cell.neighbors()) {
                val step = entryCost(neighbor)
                if (step < 0) continue
                val ticks = current.ticks + step
                val markedSteps = current.markedSteps + if (trails?.get(neighbor) == 0) 1 else 0
                val known = visits[neighbor]
                if (known == null) {
                    discover(Visit(neighbor, current.cell, ticks, false, markedSteps))
                } else if (!known.explored &&
                    (ticks < known.ticks || (ticks == known.ticks && markedSteps > known.markedSteps))
                ) {
                    frontier.remove(known)
                    known.ticks = ticks
                    known.markedSteps = markedSteps
                    known.previous = current.cell
                    frontier.add(known)
                }
            }
        }
    }

    private class Node(
        visit: Visit,
        val remaining: Int,
        val order: Int,
        private val extraMarks: Int,
        private val totalMarks: Int,
    ) {
        val cell = visit.cell
        var previous = visit.previous
        var ticks = visit.ticks
        var explored = visit.explored
        var markedSteps = visit.markedSteps
        val scoreAtMinimumTicks: Int get() = minOf(totalMarks, markedSteps + extraMarks)

        fun visit() = Visit(cell, previous, ticks, explored, markedSteps)
    }

    companion object {
        const val CELLS_PER_TICK = 256
    }
}
