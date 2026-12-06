package com.colonystories.simulation.colony.social

import com.colonystories.simulation.colony.ColonySnapshot.Colonist

data class Conversation(
    val tick: Long,
    val topic: Topic,
    val initiatorId: Long,
    val listenerId: Long,
    val initiatorFavorsIdeal: Boolean,
    val listenerFavorsIdeal: Boolean,
    val lastTieStarterId: Long?,
) {
    init {
        require(tick > 0 && initiatorId > 0 && listenerId > 0 && initiatorId != listenerId) {
            "Charla inválida"
        }
        require(lastTieStarterId == null || lastTieStarterId == initiatorId || lastTieStarterId == listenerId) {
            "Turno de charla inválido"
        }
    }

    enum class Topic(val label: String) {
        SHARING("Compartir"),
        DUTY("Cumplir con el oficio");

        internal fun ideal(person: Colonist, seed: Long): Int =
            when (this) {
                SHARING -> person.generosity(seed)
                DUTY -> person.duty(seed)
            }

        fun stance(favorsIdeal: Boolean): String =
            when (this) {
                SHARING -> if (favorsIdeal) "Compartir la comida" else "Guardar su ración"
                DUTY -> if (favorsIdeal) "Terminar la tarea primero" else "Descansar primero"
            }
    }
}
