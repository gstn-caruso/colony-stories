package com.colonystories.desktop.inspection

import com.colonystories.simulation.colonists.food.RationDecision.Status
import com.colonystories.simulation.colonists.mind.MindState.Decision
import com.colonystories.simulation.colonists.mind.MindState.Trace
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.usecases.inspection.Inspection.RationReport

internal data class DecisionStory(val headline: String, val explanation: String = "") {
    companion object {
        private val foodPressure = Regex("presión por comer [1-9]\\d*")
        private val duty = Regex("ideal del oficio [1-9]\\d*")
        private val interest = Regex("interés [23]\\b")

        fun read(decision: Decision, trace: Trace?, meal: RationReport?): DecisionStory {
            if (decision == Decision.RATION && meal != null) return food(meal)
            if (trace == null) return when (decision) {
                Decision.RATION -> DecisionStory("Todavía no tuvo que decidir qué hacer con la última porción.")
                Decision.WORK -> DecisionStory("Todavía no eligió un trabajo.")
                Decision.REST -> DecisionStory("Todavía no tuvo que decidir si parar a descansar.")
                Decision.FAMILY -> DecisionStory("Todavía no tomó decisiones sobre formar un hogar o cuidar a su familia.")
                Decision.ARMY -> DecisionStory("Todavía no tuvo tareas en la guarnición.")
                Decision.SCHOOL -> DecisionStory("Todavía no participó en una clase.")
            }
            return when (decision) {
                Decision.RATION -> previousFood(trace)
                Decision.WORK -> work(trace)
                Decision.REST -> rest(trace)
                Decision.FAMILY, Decision.ARMY, Decision.SCHOOL -> DecisionStory(trace.outcome, trace.preconscious)
            }
        }

        private fun food(meal: RationReport): DecisionStory {
            val trace = meal.trace
            val outcome = trace?.outcome.orEmpty()
            val otherFood = when {
                trace != null && outcome.startsWith("Cedió la ración y salió a recolectar") ->
                    if (trace.preconscious.isNotBlank()) "Se acordó de dónde podía buscar más comida."
                    else "Vio dónde podía buscar más comida."
                "El yo reprimió" in outcome -> "Dejó de lado las ganas de guardarse la comida."
                else -> ""
            }
            val result = when (meal.status) {
                Status.KEPT -> when {
                    "Aumentó la culpa" in outcome -> "Después de comer, le quedó culpa."
                    "Comió la ración." in outcome -> "Ya se la comió."
                    else -> ""
                }
                Status.PENDING -> "Todavía falta que la otra persona la coma."
                Status.SHARED -> "La otra persona ya comió."
                Status.CANCELLED -> "Al final, la otra persona no pudo llegar a la comida."
            }
            return DecisionStory("${meal.summary}.", sentenceGroup(otherFood, meal.reasons, result))
        }

        private fun previousFood(trace: Trace): DecisionStory {
            val choice = trace.outcome.substringBefore('\n')
            return when {
                choice.startsWith("Cedió la ración y salió") -> DecisionStory("Compartió la comida y salió a buscar más.")
                choice.startsWith("Cedió la ración") -> DecisionStory("Le dejó la última porción a otra persona.")
                choice.startsWith("Se reservó la ración") -> DecisionStory("Se guardó la última porción.")
                else -> DecisionStory("Tuvo que decidir qué hacer con la comida que quedaba.")
            }
        }

        private fun work(trace: Trace): DecisionStory {
            // Saves already contain the chosen task and its score on separate lines.
            val choice = trace.outcome.substringBefore('\n').removePrefix("Eligió ").removeSuffix(".")
            val headline = when (choice.substringBefore(" (").substringBefore(" · ")) {
                Role.GATHER.label -> if (" · Comida" in choice) "Eligió buscar comida." else "Eligió extraer piedra."
                Role.FARM.label -> "Eligió recoger comida."
                Role.LUMBER.label -> "Eligió talar un árbol."
                Role.HAUL.label -> "Eligió mover una carga."
                Role.BUILD.label -> "Eligió trabajar en una obra."
                else -> "Eligió un trabajo."
            }
            val score = trace.calculation.lineSequence().firstOrNull { it.startsWith("$choice · ") }.orEmpty()
            val reasons = buildList {
                if (foodPressure.containsMatchIn(score)) add("Tenía hambre y no encontraba comida lista para comer.")
                if ("retorno de lo reprimido" in score) add("Le pesó la falta de comida y las ganas de guardar algo para sí.")
                if ("por el trueque" in score && trace.preconscious.isNotBlank()) add(trace.preconscious)
                if ("compañía de confianza" in score) add("Le atrajo la posibilidad de trabajar con alguien de confianza.")
                if ("compañía tensa" in score) add("Le pesó la posibilidad de trabajar con alguien en quien desconfía.")
                if (duty.containsMatchIn(score)) add("Quería cumplir con su oficio.")
                if (interest.containsMatchIn(score)) add("Era una tarea que le gustaba.")
            }
            val learned = trace.outcome.substringAfterLast('\n').takeIf { it.endsWith("su osadía.") }.orEmpty()
            return DecisionStory(headline, sentenceGroup(reasons.take(2).joinToString(" "), learned))
        }

        private fun rest(trace: Trace): DecisionStory {
            val emergency = trace.calculation.startsWith("Recolección de emergencia")
            val story = when (trace.outcome.substringBefore('\n')) {
                "Reservó una plaza para descansar." -> DecisionStory(
                    "Encontró dónde dormir.",
                    if (emergency) "Siguió buscando comida hasta llegar al límite de cansancio."
                    else "El cansancio pudo más.",
                )
                "Siguió despierto." -> DecisionStory("Siguió despierto.", "No encontró una cama libre a la que pudiera llegar.")
                "Postergó el descanso para seguir trabajando." -> DecisionStory(
                    "Dejó el descanso para más tarde.",
                    if (emergency) "Primero quería conseguir comida." else "Quería seguir con el trabajo que tenía pendiente.",
                )
                else -> DecisionStory("Tuvo que decidir si parar a descansar.")
            }
            val latest = when (trace.outcome.substringAfterLast('\n')) {
                "Se recuperó y terminó el descanso." -> "Ya descansó y se recuperó."
                "Perdió la ruta a la plaza de descanso." -> "Después se quedó sin camino para llegar a la cama."
                "Empezó a descansar. El trabajo pendiente despertó culpa." -> "Se acostó, aunque le quedó culpa por el trabajo pendiente."
                "Terminó el trabajo. Se reforzó el ideal de cumplir con su oficio." -> "Terminó el trabajo y quedó con más ganas de cumplir con su oficio."
                else -> ""
            }
            val company = when {
                "\nCompañía de confianza" in trace.calculation -> "Había compañía de confianza en el refugio."
                "\nCompañía tensa" in trace.calculation -> "Compartía el refugio con alguien en quien desconfía."
                else -> ""
            }
            return story.copy(explanation = sentenceGroup(story.explanation, company, latest))
        }

        private fun sentenceGroup(vararg sentences: String): String =
            sentences.filter(String::isNotBlank).joinToString(" ")
    }
}
