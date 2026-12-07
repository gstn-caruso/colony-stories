package com.colonystories.usecases.inspection

import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.mind.MindState.Trace
import com.colonystories.simulation.colony.Colony.Activity
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldState
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.usecases.UseCases

/** Selecciona ocupantes de una casilla y prepara informes de actividad y decisiones. */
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
        val tick: Long,
        val chooser: String,
        val status: RationDecision.Status,
        val summary: String,
        val sharingIdeal: Int,
        val reasons: String,
        val trace: Trace?,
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
        val family: Trace? = null,
        val army: Trace? = null,
        val school: Trace? = null,
    )

    data class Selection(val personId: Long, val buildingId: Long, val cell: Cell?, val henId: Long = 0)

    data class DamageEntry(val site: Building, val underAttack: Boolean, val dismantling: Boolean)

    data class DamageReport(
        val completed: Int,
        val damaged: Int,
        val needsRepair: Int,
        val trailCellsToMaintain: Int,
        val entries: List<DamageEntry>,
    )

    val INSPECT_CELL = UseCases.Key<CellRequest, Selection>("inspection.cell")
    val ACTIVITY = UseCases.Key<ActivityRequest, Activity>("inspection.activity")
    val LAST_RATION = UseCases.Key<LastRationRequest, RationReport?>("inspection.lastRation")
    val MIND = UseCases.Key<MindRequest, MindReport>("inspection.mind")
    val DAMAGE = UseCases.Key<WorldSnapshot, DamageReport>("inspection.damage")

    fun register(useCases: UseCases) {
        useCases.register(INSPECT_CELL, ::inspectCell)
        useCases.register(ACTIVITY) { it.world.colony().activityDetails(it.person) }
        useCases.register(LAST_RATION, ::lastRation)
        useCases.register(MIND, ::mind)
        useCases.register(DAMAGE, ::damage)
    }

    private fun damage(snapshot: WorldSnapshot): DamageReport {
        val colony = checkNotNull(snapshot.colony)
        val completed = colony.buildings.filter(Building::complete)
        val raid = colony.tradeRelations.conflict.raid
        val attackedPost = raid?.takeIf { it.soldiers.any { soldier -> soldier.attacking } }?.postId
        val entries = completed.filter { it.condition < ColonySnapshot.FULL_CONDITION || it.id == attackedPost }
            .map { DamageEntry(it, it.id == attackedPost, it.id in colony.dismantling) }
            .sortedWith(compareBy<DamageEntry> { it.site.condition }.thenBy { it.site.id })
        return DamageReport(
            completed.size,
            entries.count { it.site.condition < ColonySnapshot.FULL_CONDITION },
            entries.count { !it.dismantling && it.site.needsRepair() },
            snapshot.map.groundWear.values.count { it.needsTrailRepair() },
            entries,
        )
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
            state.family,
            state.army,
            state.school,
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
                "${chooser.name} se guardó la última porción"
            } else {
                "${chooser.name} le dejó la última porción a $other"
            }
        return RationReport(
            decision.tick,
            chooser.name,
            decision.status,
            summary,
            decision.generosity,
            rationReasons(decision, chooser.name, other),
            chooser.mind.ration?.takeIf { it.tick == decision.tick },
        )
    }

    private fun rationReasons(decision: RationDecision, chooser: String, other: String): String {
        if (decision.urgent) return "Tenía demasiada hambre para compartirla."
        val reasons = buildList {
            if (decision.reciprocityBonus > 0) add("$other ya le había dado comida antes")
            if (decision.sharingBonus > 0) add("Varias veces habían compartido comida con $chooser")
            if (decision.otherHungrier) add("$other tenía más hambre")
            if (decision.hungerPenalty > 0) add("A $chooser le pesó acordarse de cuando pasó hambre")
        }
        return if (reasons.isEmpty()) "" else reasons.joinToString(". ", postfix = ".")
    }

    private fun inspectCell(input: CellRequest): Selection {
        val cell = input.cell
        val colony = input.world.colony()
        val building = colony.buildingAt(cell) ?: colony.floorAt(cell)
        val people = input.view.colonists.filter { it.position == cell }
        val hens = input.view.hens.filter { it.position == cell }
        val previousPerson = people.indexOfFirst { it.id == input.previousPersonId }
        if (previousPerson < 0) {
            val previous = hens.indexOfFirst { it.id == input.previousHenId }
            val hen = hens.getOrNull(previous + 1)
            if (hen != null) return Selection(0, 0, null, henId = hen.id)
        }
        val person = people.getOrNull(previousPerson + 1)
            ?: people.firstOrNull()?.takeIf { building == null && hens.isEmpty() && people.size > 1 }
        return if (person != null) Selection(person.id, 0, null)
        else Selection(0, building?.id ?: 0, cell)
    }
}
