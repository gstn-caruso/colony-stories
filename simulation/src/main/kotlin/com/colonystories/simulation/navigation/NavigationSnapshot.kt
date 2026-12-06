package com.colonystories.simulation.navigation

import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.Terrain
import java.util.List.copyOf as immutableList

@ConsistentCopyVisibility
data class NavigationSnapshot
private constructor(
    val goal: Cell,
    val route: List<Cell>,
    val search: List<Visit>,
    val stepTicks: Int,
) {
    init {
        require(
            route.isEmpty() != search.isEmpty() &&
                stepTicks in 0 until Terrain.MAX_MOVEMENT_TICKS &&
                if (route.isEmpty()) stepTicks == 0
                else route.last() == goal || (route.size == 1 && stepTicks > 0)
        ) {
            "Estado de navegación inválido"
        }
    }

    /** Listed in discovery order, including settled visits needed to reconstruct a route. */
    data class Visit(
        val cell: Cell,
        val previous: Cell?,
        val ticks: Int,
        val explored: Boolean,
        val markedSteps: Int = 0,
    ) {
        init {
            require(ticks >= 0 && (previous == null) == (ticks == 0) && markedSteps in 0..ticks) {
                "Visita de navegación inválida"
            }
        }
    }

    companion object {
        operator fun invoke(
            goal: Cell,
            route: List<Cell>,
            search: List<Visit>,
            stepTicks: Int,
        ): NavigationSnapshot =
            NavigationSnapshot(goal, immutableList(route), immutableList(search), stepTicks)
    }
}
