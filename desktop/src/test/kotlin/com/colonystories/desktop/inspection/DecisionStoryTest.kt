package com.colonystories.desktop.inspection

import com.colonystories.simulation.colonists.mind.MindState.Decision
import com.colonystories.simulation.colonists.mind.MindState.Trace
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class DecisionStoryTest {
    @Test
    fun workSummaryUsesTheChosenTasksScoreInsteadOfItsAlternatives() {
        val trace = Trace(
            3, "Hambre 200 · buscó una ración y no encontró", "", "", """
                Recolección · Comida (3, 1) · 4 = interés 3 + ideal del oficio 0 + presión por comer 1
                Tala (3, 2) · 2 = interés 0 + ideal del oficio 2 + presión por comer 0
            """.trimIndent(), "Eligió Tala (3, 2).",
        )

        assertEquals(
            DecisionStory("Eligió talar un árbol.", "Quería cumplir con su oficio."),
            DecisionStory.read(Decision.WORK, trace, null),
        )
    }

    @Test
    fun restSummaryExplainsWhyTheColonistRemainedAwake() {
        val trace = Trace(8, "Cansancio 90", "", "", "Descansar · sin cama libre y accesible", "Siguió despierto.")

        assertEquals(
            DecisionStory("Siguió despierto.", "No encontró una cama libre a la que pudiera llegar."),
            DecisionStory.read(Decision.REST, trace, null),
        )
    }
}
