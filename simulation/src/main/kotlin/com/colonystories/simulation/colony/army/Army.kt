package com.colonystories.simulation.colony.army

import com.colonystories.simulation.map.Cell

data class Army(
    val yard: Cell? = null,
    val postId: Long? = null,
    val recruits: Map<Long, Recruit> = emptyMap(),
) {
    data class Recruit(
        val practiceTicks: Int = 0,
        val equipped: Boolean = false,
        val lastInterceptAt: Long? = null,
    ) {
        init {
            require(practiceTicks in 0..TRAINING_TICKS && (equipped || practiceTicks == 0) &&
                (lastInterceptAt == null || (trained && lastInterceptAt > 0))
            ) { "Instrucción o defensa inválida" }
        }

        val trained: Boolean get() = practiceTicks == TRAINING_TICKS
    }

    enum class Duty(val label: String) {
        HUNGRY("Pausa por hambre"),
        RESTING("Pausa por descanso"),
        CARE("Atendiendo a su hijo"),
        WEAK("Pausa por salud"),
        BLOCKED("Sin acceso o espacio"),
        NO_YARD("Falta designar el patio"),
        NO_EQUIPMENT("Faltan dos unidades de madera accesibles en el acopio"),
        TO_YARD("En camino al patio"),
        TRAINING("Practicando"),
        READY("Instrucción completa"),
        TO_POST("En camino al puesto"),
        ON_GUARD("En posición"),
    }

    companion object {
        const val EQUIPMENT_WOOD = 2
        const val TRAINING_TICKS = 360
    }
}
