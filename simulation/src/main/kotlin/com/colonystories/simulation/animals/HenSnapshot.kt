package com.colonystories.simulation.animals

import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.NavigationSnapshot
import com.colonystories.simulation.world.WorldCalendar

data class HenSnapshot(
    val id: Long,
    val position: Cell,
    val homeId: Long? = null,
    val hunger: Int = 26,
    val fatigue: Int = 0,
    val instinct: Instinct = Instinct.WAIT,
    val reason: Reason = Reason.IDLE,
    val destination: Cell? = null,
    val retryTicks: Int = 0,
    val eatenToday: Int = 0,
    val layingProgress: Int = 0,
    val navigation: NavigationSnapshot? = null,
) {
    init {
        require(id > 0 && (homeId == null || homeId > 0)) { "Identificación de gallina inválida" }
        require(hunger in 0..100 && fatigue in 0..100) { "Necesidades de gallina inválidas" }
        require(retryTicks in 0..RETRY_TICKS && eatenToday in 0..WorldCalendar.TICKS_PER_DAY)
        require(layingProgress in 0..EGG_PROGRESS) { "Avance de puesta inválido" }
        require(navigation == null || navigation.goal == destination)
    }

    val eggReady: Boolean
        get() = layingProgress == EGG_PROGRESS

    enum class Instinct(val label: String) {
        FLEE("Huir"),
        FORAGE("Buscar comida"),
        REST("Descansar"),
        NEST("Ir al nido"),
        WANDER("Deambular"),
        WAIT("Esperar"),
    }

    enum class Reason(val label: String) {
        FELLING("Percibe una tala cercana"),
        DISMANTLING("Percibe un desmontaje cercano"),
        CONSTRUCTION("Sale de la obra antes de que cierre"),
        HUNGRY("Tiene hambre"),
        NIGHT("Busca refugio al anochecer"),
        NIGHT_OUTSIDE("Descansa donde pudo llegar"),
        TIRED("Necesita recuperarse"),
        EGG_READY("Tiene un huevo listo para poner"),
        EXPLORING("Recorre los alrededores"),
        NO_FORAGE("No encuentra forraje accesible"),
        NO_NEST("El nido está lleno o queda fuera de alcance"),
        IDLE("Se queda cerca de donde está"),
    }

    companion object {
        const val HENS_PER_COOP = 2
        internal const val EGG_PROGRESS = 4
        internal const val RETRY_TICKS = 6
    }
}
