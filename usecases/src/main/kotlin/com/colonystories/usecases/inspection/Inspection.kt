package com.colonystories.usecases.inspection

import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.mind.MindState.Trace
import com.colonystories.simulation.colony.Colony.ActivityState
import com.colonystories.simulation.colony.Colony.IdleAge
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.economy.production.FoodPlot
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

    data class Activity(val description: String, val reason: String, val lacksFood: Boolean, val lacksBed: Boolean)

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
        useCases.register(ACTIVITY, ::activity)
        useCases.register(LAST_RATION, ::lastRation)
        useCases.register(MIND, ::mind)
        useCases.register(DAMAGE, ::damage)
    }

    private fun activity(request: ActivityRequest): Activity {
        val person = request.person
        val job = person.job
        val state = request.world.colony().activityState(person)
        val site = state.site
        val target = if (site == null) "acopio" else site.type.label.lowercase()
        val activity =
            when (job.action) {
                Action.CHOP ->
                    if (person.position == job.destination)
                        (if (site == null) "Talando un árbol" else "Talando para la obra")
                    else
                        (if (site == null) "Caminando al árbol" else "Buscando madera para la obra")

                Action.HARVEST -> when {
                    site != null -> "Despejando cultivos y arbustos de la obra"
                    job.reason == JobReason.FOOD_SHORTAGE && person.position != job.destination -> "Buscando comida"
                    else -> when (state.crop) {
                        null -> "Recolectando bayas"
                        FoodPlot.Kind.VEGETABLE -> "Cosechando lechuga"
                        FoodPlot.Kind.ORCHARD -> "Cosechando manzanas"
                        FoodPlot.Kind.COOP -> "Recogiendo huevos"
                    }
                }

                Action.QUARRY ->
                    if (person.position == job.destination) "Extrayendo piedra"
                    else "Caminando a la roca"
                Action.PICK_UP -> "Buscando " + job.units + " de " + checkNotNull(job.resource).label
                Action.DELIVER ->
                    "Llevando " + job.units + " de " + checkNotNull(job.resource).label + " · " + target
                Action.EAT -> "Yendo a comer"
                Action.REST -> if (person.inBed()) "Durmiendo" else "Yendo a dormir"
                Action.WORK -> (if (site!!.complete) "Reparando " else "Construyendo ") + target
                Action.REPAIR_TRAIL -> "Manteniendo el sendero"
                Action.DISMANTLE -> "Desmontando " + target
                Action.MOVE -> if (job.reason == JobReason.BURIAL) "Atendiendo un entierro" else "Despejando la obra"
                Action.SHELTER -> when (job.reason) {
                    JobReason.STUDYING -> if (person.position == job.destination) "En clase" else "Yendo a la escuela"
                    JobReason.TEACHING -> if (person.position == job.destination) "Enseñando" else "Yendo a enseñar"
                    else -> if (person.position == job.destination) "En la cabaña · " + waiting(person.role, state.awaitingMaterials)
                    else "Yendo al refugio"
                }

                Action.IDLE -> when (checkNotNull(state.idleAge)) {
                    IdleAge.INFANT -> "Recibe cuidados de su familia"
                    IdleAge.SCHOOL_AGE -> "Fuera de clase"
                    IdleAge.CHILD -> "Menor a cargo de su familia"
                    IdleAge.ADULT -> waiting(person.role, state.awaitingMaterials)
                }
            }
        return Activity(activity, choiceReason(job, state), state.lacksFood, state.lacksBed)
    }

    private fun choiceReason(job: Job, state: ActivityState): String {
        val verb =
            when (job.action) {
                Action.CHOP -> "talar"
                Action.HARVEST ->
                    if (state.crop != null) "cosechar"
                    else "recolectar"
                Action.QUARRY -> "extraer piedra"
                Action.PICK_UP,
                Action.DELIVER -> "transportar"
                Action.WORK ->
                    if (checkNotNull(state.site).complete) "reparar" else "construir"
                Action.REPAIR_TRAIL -> "mantener el sendero"
                Action.DISMANTLE -> "desmontar"
                else -> ""
            }
        return when (job.reason) {
            JobReason.NONE,
            JobReason.FATIGUE -> ""
            JobReason.ONGOING_WORK -> "Continúa el trabajo en curso"
            JobReason.OWN_PROFESSION -> "Eligió " + verb + " porque es su oficio"
            JobReason.PREFERRED_WORK -> "Prefirió " + verb + " porque le atraía más"
            JobReason.HELPING -> "Eligió " + verb + " al no encontrar trabajo de su oficio"
            JobReason.AVAILABLE_WORK -> "Eligió " + verb + " entre los trabajos disponibles"
            JobReason.CRITICAL_HUNGER -> "Necesita comer"
            JobReason.CLEAR_PATH -> "Deja paso para terminar la obra"
            JobReason.SHELTER -> "Busca refugio mientras espera trabajo"
            JobReason.SECURE_CARGO -> "Busca un lugar donde dejar su carga"
            JobReason.EMERGENCY_HARVEST -> "Cedió la última ración y busca otra fuente de comida"
            JobReason.FOOD_SHORTAGE -> "Busca comida porque se agotaron las raciones accesibles"
            JobReason.INFANT_CARE -> "Lleva una ración al bebé"
            JobReason.MILITARY_TRAINING -> "Se dirige al patio de instrucción"
            JobReason.MILITARY_DEFENSE -> "Ocupa su posición en la guarnición"
            JobReason.BURIAL -> "Traslada los restos a una sepultura reservada"
            JobReason.STUDYING -> "Asiste a clase en la escuela"
            JobReason.TEACHING -> "Da clase en la escuela"
        }
    }

    private fun waiting(role: Role, site: Building?): String {
        if (site != null) {
            val missing = site.cost() - site.delivered
            val prefix = if (missing == 1) "Falta" else "Faltan"
            return "$prefix $missing de ${site.material().label}"
        }
        return if (role == Role.HAUL) "Espera recursos o espacio de acopio" else "Espera una tarea disponible"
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
                input.colony.residentName(dynamics.identificationFigure).orEmpty()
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
        val other = checkNotNull(input.colony.residentName(decision.otherId))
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
