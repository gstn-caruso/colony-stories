package com.colonystories.simulation.colonists.food

import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.map.Cell

data class RationDecision(
    val tick: Long,
    val otherId: Long,
    val ration: Cell,
    val status: Status,
    val predisposition: Int,
    val generosity: Int,
    val sharingBonus: Int,
    val reciprocityBonus: Int,
    val otherHungrier: Boolean,
    val hungerPenalty: Int,
    val urgent: Boolean,
) {
    enum class Status {
        KEPT,
        PENDING,
        SHARED,
        CANCELLED,
    }

    internal data class Evaluation(
        val decision: RationDecision,
        val harvest: Boolean,
        val repression: Boolean,
        val trace: MindState.Trace,
    )

    fun resolveShare(eaten: Boolean): RationDecision {
        return RationDecision(
            tick,
            otherId,
            ration,
            if (eaten) Status.SHARED else Status.CANCELLED,
            predisposition,
            generosity,
            sharingBonus,
            reciprocityBonus,
            otherHungrier,
            hungerPenalty,
            urgent,
        )
    }

    init {

        require(
            !(tick < 1 ||
                otherId < 1 ||
                predisposition < 1 ||
                predisposition > 2 ||
                generosity < 0 ||
                generosity > 4 ||
                sharingBonus < 0 ||
                sharingBonus > 2 ||
                reciprocityBonus < 0 ||
                reciprocityBonus > 2 ||
                hungerPenalty < 0 ||
                hungerPenalty > 2)
        ) {
            "Decisión sobre la última ración inválida"
        }
    }

    companion object {
        private const val HUNGER_DIFF = 60
        const val KEEP_HUNGER: Int = 480
        private const val SHARING_THRESHOLD = 2

        internal fun evaluate(
            tick: Long,
            seed: Long,
            person: Colonist,
            other: Colonist,
            ration: Cell,
            alternative: Cell?,
            travelTicks: Int,
            unavailable: String?,
            trust: Int,
        ): Evaluation {
            val predisposition = person.sharingPredisposition(seed)
            val generosity = person.generosity(seed)
            val sharingBonus = person.scarcity.sharingBonus()
            val reciprocityBonus = person.scarcity.reciprocityBonus(other.id)
            val trustModifier = when {
                trust <= -2 -> -1
                trust >= 2 && reciprocityBonus == 0 -> 1
                else -> 0
            }
            val otherHungrier = other.hunger - person.hunger >= HUNGER_DIFF
            val hungerPenalty = person.scarcity.hungerPenalty(tick)
            val guilt = person.mind.solidarityGuilt(tick)
            val urgent = person.hunger >= KEEP_HUNGER
            val otherHungerBonus = if (otherHungrier) 1 else 0
            val shareScore: Int =
                (generosity + sharingBonus + reciprocityBonus + trustModifier + otherHungerBonus + guilt -
                    SHARING_THRESHOLD -
                    hungerPenalty)
            val harvest = !urgent && alternative != null && shareScore + 1 >= 0
            val share = !urgent && (shareScore >= 0 || harvest)
            val conflict =
                share &&
                    !harvest &&
                    generosity >= SHARING_THRESHOLD &&
                    other.hunger >= person.hunger &&
                    (person.hunger >= (KEEP_HUNGER + ColonySnapshot.HUNGER_CRITICAL) / 2 ||
                        hungerPenalty > 0)
            val status = if (share) Status.PENDING else Status.KEPT
            val decision =
                RationDecision(
                    tick,
                    other.id,
                    ration,
                    status,
                    predisposition,
                    generosity,
                    sharingBonus,
                    reciprocityBonus,
                    otherHungrier,
                    hungerPenalty,
                    urgent,
                )
            val visible =
                alternative != null &&
                    person.position.distanceTo(alternative) <= MindState.PERCEPTION_RADIUS
            var conscious =
                ("Hambre propia " +
                    person.hunger +
                    " · " +
                    other.name +
                    " " +
                    other.hunger +
                    " · Una ración en " +
                    coordinates(ration))
            if (alternative != null && visible)
                conscious += " · Comida visible en " + coordinates(alternative)
            val recalled =
                if (alternative != null && !visible)
                    "Evocó la representación de una fuente de comida en " + coordinates(alternative)
                else ""
            val unconscious =
                ("Ello · satisfacción inmediata según el principio de placer" +
                    "\nHuellas mnémicas de privación −" +
                    hungerPenalty +
                    "\nSuperyó · ideal de compartir " +
                    generosity +
                    " + culpa inconsciente " +
                    guilt)
            val trustTerm = if (trustModifier < 0) " − desconfianza 1" else " + confianza $trustModifier"
            var calculation =
                ("Quedarse con la ración 0" +
                    "\nCeder " +
                    shareScore +
                    " = ideal de compartir " +
                    generosity +
                    " + ayuda recibida " +
                    sharingBonus +
                    " + reciprocidad " +
                    reciprocityBonus +
                    trustTerm +
                    " + hambre ajena " +
                    otherHungerBonus +
                    " + culpa " +
                    guilt +
                    " − umbral " +
                    SHARING_THRESHOLD +
                    " − huellas de privación " +
                    hungerPenalty)
            if (alternative == null) calculation += "\nCeder y recolectar · " + unavailable
            else
                calculation +=
                    "\nCeder y recolectar " +
                        (shareScore + 1) +
                        " · ruta de " +
                        travelTicks +
                        " ticks"
            calculation +=
                if (urgent) "\nComer tiene prioridad con hambre propia de al menos " + KEEP_HUNGER
                else "\nDesempate · recolectar, ceder, quedarse"
            val outcome =
                if (harvest) "Cedió la ración y salió a recolectar."
                else if (share) "Cedió la ración. Espera que " + other.name + " la coma."
                else "Se reservó la ración."
            return Evaluation(
                decision,
                harvest,
                conflict,
                MindState.Trace(
                    tick,
                    conscious,
                    recalled,
                    unconscious,
                    calculation,
                    outcome,
                ),
            )
        }

        private fun coordinates(cell: Cell): String {
            return "(" + cell.x + ", " + cell.y + ")"
        }
    }
}
