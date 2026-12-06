package com.colonystories.usecases

import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.map.Cell
import com.colonystories.usecases.inspection.Inspection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

internal class InspectionTest {
    @Test
    fun technicalFoodDetailsBelongToThePersonWhoMadeTheDisplayedChoice() {
        val giverTrace = MindState.Trace(9, "Hambre", "", "", "Ceder 2", "Cedió la ración.")
        val receiverTrace = MindState.Trace(4, "Hambre", "", "", "Ceder −1", "Se reservó la ración.")
        val giver = colonist(1, "Alba", giverTrace, otherId = 2, decisionTick = 9)
        val receiver = colonist(2, "Bruno", receiverTrace, otherId = 1, decisionTick = 4)
        val useCases = UseCases().also(Inspection::register)
        val colony = ColonySnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), listOf(giver, receiver))
        val report = checkNotNull(useCases.execute(Inspection.LAST_RATION, Inspection.LastRationRequest(colony, receiver)))

        assertEquals("Alba le dejó la última porción a Bruno", report.summary)
        assertEquals(9L, report.tick)
        assertEquals(giverTrace, report.trace)

        val giverWithNewerTrace = giver.withMind(
            MindState.EMPTY.withTrace(MindState.Decision.RATION, giverTrace.copy(tick = 10)),
        )
        val laterColony = ColonySnapshot(
            emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), listOf(giverWithNewerTrace, receiver),
        )
        val laterReport = checkNotNull(
            useCases.execute(Inspection.LAST_RATION, Inspection.LastRationRequest(laterColony, receiver)),
        )
        assertEquals(report.summary, laterReport.summary)
        assertNull(laterReport.trace)
    }

    private fun colonist(id: Long, name: String, trace: MindState.Trace, otherId: Long, decisionTick: Long): Colonist {
        val portion = Cell(2, 2)
        val decision = RationDecision(
            decisionTick, otherId, portion, RationDecision.Status.SHARED,
            predisposition = 2, generosity = 2, sharingBonus = 0, reciprocityBonus = 0,
            otherHungrier = false, hungerPenalty = 0, urgent = false,
        )
        return Colonist(id, name, Cell(id.toInt(), 1), Role.FREE, 0, Job.IDLE)
            .withScarcity(ScarcityMemory.EMPTY.withDecision(decision))
            .withMind(MindState.EMPTY.withTrace(MindState.Decision.RATION, trace))
    }
}
