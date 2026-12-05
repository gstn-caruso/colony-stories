package com.colonystories.inspection

import com.colonystories.UseCases
import com.colonystories.simulation.Cell
import com.colonystories.simulation.Colony.Activity
import com.colonystories.simulation.ColonySnapshot
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.MindState.Trace
import com.colonystories.simulation.RationDecision
import com.colonystories.simulation.WorldState

object Inspection {
    data class CellRequest(
        val world: WorldState,
        val cell: Cell,
        val previousPersonId: Long,
        val view: ColonySnapshot,
        val previousHenId: Long = 0,
    )

    data class ActivityRequest(val world: WorldState, val person: Colonist)

    data class LastRationRequest(val colony: ColonySnapshot, val person: Colonist)

    data class RationReport(
        val status: RationDecision.Status,
        val summary: String,
        val sharingIdeal: Int,
        val reasons: String,
    )

    data class MindRequest(val colony: ColonySnapshot, val person: Colonist, val seed: Long)

    data class MindReport(
        val sharingIdeal: Int,
        val workIdeal: Int,
        val identification: String,
        val repressed: Boolean,
        val ration: Trace?,
        val work: Trace?,
        val rest: Trace?,
    )

    data class Selection(val personId: Long, val buildingId: Long, val cell: Cell?, val henId: Long = 0)

    val INSPECT_CELL = UseCases.Key<CellRequest, Selection>("inspection.cell")
    val ACTIVITY = UseCases.Key<ActivityRequest, Activity>("inspection.activity")
    val LAST_RATION = UseCases.Key<LastRationRequest, RationReport?>("inspection.lastRation")
    val MIND = UseCases.Key<MindRequest, MindReport>("inspection.mind")

    fun register(useCases: UseCases) {
        useCases.register(INSPECT_CELL, ::inspectCell)
        useCases.register(ACTIVITY) { it.world.colony().activityDetails(it.person) }
        useCases.register(LAST_RATION, ::lastRation)
        useCases.register(MIND, ::mind)
    }

    private fun mind(input: MindRequest): MindReport {
        val person = input.person
        val state = person.mind
        val dynamics = state.dynamics
        val identification =
            if (dynamics.identificationFigure > 0) {
                input.colony.colonists.first { it.id == dynamics.identificationFigure }.name
            } else {
                ""
            }
        return MindReport(
            person.generosity(input.seed),
            person.duty(input.seed),
            identification,
            dynamics.repressionTick != 0L,
            state.ration,
            state.work,
            state.rest,
        )
    }

    private fun lastRation(input: LastRationRequest): RationReport? {
        var chooser = input.person
        var latest = chooser.scarcity.lastDecision
        for (candidate in input.colony.colonists) {
            val recent = candidate.scarcity.lastDecision ?: continue
            if (
                recent.otherId == input.person.id && (latest == null || recent.tick > latest.tick)
            ) {
                chooser = candidate
                latest = recent
            }
        }
        val decision = latest ?: return null
        val other = input.colony.colonists.first { it.id == decision.otherId }.name
        val summary =
            if (decision.status == RationDecision.Status.KEPT) {
                "${chooser.name} se reservó la ración"
            } else {
                "${chooser.name} le cedió la ración a $other"
            }
        return RationReport(
            decision.status,
            summary,
            decision.generosity,
            rationReasons(decision, chooser.name, other),
        )
    }

    private fun rationReasons(decision: RationDecision, chooser: String, other: String): String {
        if (decision.urgent) return "Tenía demasiada hambre para cederla."
        val reasons = buildList {
            if (decision.status == RationDecision.Status.CANCELLED) add("$other perdió la ruta")
            if (decision.reciprocityBonus > 0) add("$other ya le había cedido comida")
            if (decision.sharingBonus > 0) add("$chooser había recibido varias cesiones")
            if (decision.otherHungrier) add("$other tenía más hambre")
            if (decision.hungerPenalty > 0)
                add("Pesaron las huellas mnémicas de la privación de $chooser")
        }
        return if (reasons.isEmpty()) "" else reasons.joinToString(". ", postfix = ".")
    }

    private fun inspectCell(input: CellRequest): Selection {
        val cell = input.cell
        val colony = input.world.colony()
        val building = colony.buildingAt(cell) ?: colony.floorAt(cell)
        val people = input.view.colonists
        val hens = input.view.hens.filter { it.position == cell }
        if (hens.isNotEmpty()) {
            val previous = hens.indexOfFirst { it.id == input.previousHenId }
            val personIsSelected = people.any { it.id == input.previousPersonId && it.position == cell }
            val hen = hens.getOrNull(previous + 1)
            if (hen != null && !personIsSelected) return Selection(0, 0, null, henId = hen.id)
            if (!personIsSelected) {
                val person = people.firstOrNull { it.position == cell }
                if (person != null) return Selection(person.id, 0, null)
            }
            return Selection(0, building?.id ?: 0, cell)
        }
        if (
            building != null &&
                people.any { it.id == input.previousPersonId && it.position == cell }
        ) {
            return Selection(0, building.id, cell)
        }
        val person = people.firstOrNull { it.position == cell && it.id != input.previousPersonId }
        return if (person != null) Selection(person.id, 0, null)
        else Selection(0, building?.id ?: 0, cell)
    }
}
