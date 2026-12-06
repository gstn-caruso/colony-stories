package com.colonystories.simulation.colony.social

/** A completed event and its effective changes to each participant's trust in the other. */
sealed interface ChronicleEntry {
    val tick: Long
    val actorId: Long
    val otherId: Long
    val actorTrustChange: Int
    val otherTrustChange: Int

    data class Milestone(
        override val tick: Long,
        val kind: Kind,
        override val actorId: Long,
    ) : ChronicleEntry {
        override val otherId: Long get() = 0
        override val actorTrustChange: Int get() = 0
        override val otherTrustChange: Int get() = 0

        enum class Kind { ARRIVAL, BIRTH, ADULTHOOD, MILITARY_VICTORY }
    }

    data class Talk(
        override val tick: Long,
        override val actorId: Long,
        override val otherId: Long,
        val topic: Conversation.Topic,
        val agreed: Boolean,
        override val actorTrustChange: Int,
        override val otherTrustChange: Int,
    ) : ChronicleEntry {
        init {
            val changes = if (agreed) 0..1 else -1..0
            require(actorTrustChange in changes && otherTrustChange in changes) {
                "Cambio de confianza inválido para la charla"
            }
        }
    }

    /** The actor gave or kept the food. The recipient or witness is the other participant. */
    data class Food(
        override val tick: Long,
        override val actorId: Long,
        override val otherId: Long,
        val kind: Relationship.FoodGesture.Kind,
        override val otherTrustChange: Int,
    ) : ChronicleEntry {
        override val actorTrustChange: Int get() = 0

        init {
            val changes = minOf(0, kind.trustChange)..maxOf(0, kind.trustChange)
            require(otherTrustChange in changes) { "Cambio de confianza inválido para el gesto" }
        }
    }
}
