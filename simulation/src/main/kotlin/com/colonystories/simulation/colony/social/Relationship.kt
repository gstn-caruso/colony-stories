package com.colonystories.simulation.colony.social

data class Relationship(val trust: Int, val lastFoodGesture: FoodGesture? = null) {
    init {
        require(trust in TRUST_RANGE) { "Confianza fuera de rango" }
    }

    data class Direction(val fromId: Long, val toId: Long) {
        init {
            require(fromId > 0 && toId > 0 && fromId != toId) { "Vínculo inválido" }
        }
    }

    data class FoodGesture(val tick: Long, val kind: Kind) {
        init {
            require(tick > 0) { "Recuerdo de comida inválido" }
        }

        enum class Kind(val trustChange: Int) {
            RECEIVED_RATION(2),
            WITNESSED_RATION_KEPT(-2),
        }
    }

    internal fun adjust(change: Int, foodGesture: FoodGesture? = null): Relationship =
        Relationship((trust + change).coerceIn(TRUST_RANGE), foodGesture ?: lastFoodGesture)

    companion object {
        val TRUST_RANGE = -4..4
        val NEUTRAL = Relationship(0)
    }
}
