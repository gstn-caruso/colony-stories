package com.colonystories.simulation.navigation

import com.colonystories.simulation.map.Cell
import java.util.TreeMap

/**
 * Conserva las búsquedas en curso de los colonos y reutiliza los costos de viaje.
 * La colonia decide qué casillas son transitables y avisa cuando cambia el paso.
 */
internal class ColonyNavigation(
    private val width: Int,
    private val height: Int,
    private val entryCost: (Cell) -> Int,
    private val isBedFoot: (Cell) -> Boolean,
    private val trailDistances: () -> TrailDistances?,
    private val minimumEntryCost: () -> Int,
) {
    private val navigators = TreeMap<Long, Navigator>()
    private val routes = LinkedHashMap<Cell, Routes>(ROUTE_CACHE_SIZE, .75f, true)
    private var routeCosts: Routes.Costs? = null

    fun restore(personId: Long, state: NavigationSnapshot?) {
        navigators[personId] = Navigator(state, trailDistances, minimumEntryCost)
    }

    fun remove(personId: Long) { navigators.remove(personId) }

    fun navigator(personId: Long): Navigator = navigators.getValue(personId)

    fun passable(cell: Cell): Boolean = entryCost(cell) >= 0

    fun snapshot(): Map<Long, NavigationSnapshot> {
        val result = TreeMap<Long, NavigationSnapshot>()
        for ((id, navigator) in navigators) {
            val state = navigator.snapshot() ?: continue
            result[id] = state
        }
        return result
    }

    fun routesFrom(cell: Cell): Routes {
        routes[cell]?.let { return it }
        val costs = routeCosts ?: Routes.Costs(width, height, entryCost).also { routeCosts = it }
        if (routes.size >= ROUTE_CACHE_SIZE) routes.pollFirstEntry()
        return Routes(costs, cell, allowBlockedStart = isBedFoot(cell)).also { routes[cell] = it }
    }

    fun accessChanged() {
        clearCosts()
        navigators.values.forEach(Navigator::invalidate)
    }

    fun trailMarksChanged() {
        navigators.values.forEach(Navigator::invalidateSearch)
    }

    fun doorChanged(door: Cell, opened: Boolean, opener: Navigator?) {
        clearCosts()
        for (navigator in navigators.values) {
            if (navigator != opener) navigator.doorChanged(door, opened)
        }
    }

    private fun clearCosts() {
        routes.clear()
        routeCosts = null
    }

    private companion object {
        const val ROUTE_CACHE_SIZE = 64
    }
}
