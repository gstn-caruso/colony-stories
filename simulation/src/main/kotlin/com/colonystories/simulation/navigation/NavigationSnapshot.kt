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
    val stepProgress: Int,
) {
    init {
        require(
            route.isEmpty() != search.isEmpty() &&
                stepProgress in 0 until Terrain.MAX_MOVEMENT_TICKS * COLONIST_POINTS_PER_TICK &&
                if (route.isEmpty()) stepProgress == 0
                else route.last() == goal || (route.size == 1 && stepProgress > 0)
        ) {
            "Estado de navegación inválido"
        }
    }

    /** Listed in discovery order. Travel costs and step progress use points for colonists and ticks for hens. */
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
        const val COLONIST_POINTS_PER_TICK = 4

        operator fun invoke(
            goal: Cell,
            route: List<Cell>,
            search: List<Visit>,
            stepProgress: Int,
        ): NavigationSnapshot =
            NavigationSnapshot(goal, immutableList(route), immutableList(search), stepProgress)
    }
}
