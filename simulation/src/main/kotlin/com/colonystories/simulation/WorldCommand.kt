package com.colonystories.simulation

/** Órdenes programadas del escenario técnico. Las designaciones jugables se aplican en [Colony]. */
sealed interface WorldCommand {
    data class SetTerrain(val x: Int, val y: Int, val terrain: Terrain) : WorldCommand
}
