package com.colonystories.simulation.world

import com.colonystories.simulation.colony.Colony
import com.colonystories.simulation.map.Terrain

/** Órdenes programadas del escenario técnico. Las designaciones jugables se aplican en [Colony]. */
sealed interface WorldCommand {
    data class SetTerrain(val x: Int, val y: Int, val terrain: Terrain) : WorldCommand
}
