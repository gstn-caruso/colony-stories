package com.colonystories.simulation.colony.work

import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colonists.mind.MindState.Decision
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.ColonySnapshot.ProfessionInterest
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.trade.ColonyTrade
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.NavigationSnapshot.Companion.COLONIST_POINTS_PER_TICK
import com.colonystories.simulation.navigation.Routes
import kotlin.math.max
import kotlin.math.min

/** Elige una tarea con las oportunidades disponibles y registra los motivos en la mente del colono. */
internal class WorkSelection(
    private val seed: Long,
    private val economy: Economy,
    private val trade: ColonyTrade,
    private val workCompany: (Long, Cell, Role) -> Int,
) {
    fun choose(
        person: Colonist,
        tick: Long,
        access: Routes,
        availableWork: (Role, TradePolitics.Reaction.Kind?) -> Job?,
    ): Colonist? {
        val own = person.role
        val interests = person.professionInterests(seed)
        val boldness = person.boldness(seed)
        val requiredGap = if (boldness <= 1) 3 else if (boldness == 2) 2 else 1
        val hungry = person.hunger >= ColonySnapshot.HUNGER_CRITICAL / 2
        val repressed = person.mind.dynamics.isRepressed(tick)
        val meal =
            if (hungry || repressed)
                economy.meal(
                    person,
                    access::distance,
                )
            else null
        val lacksMeal = hungry && meal == null
        val returns =
            repressed &&
                (meal == null ||
                    economy.isOnlyFreeRation(
                        meal,
                        access::distance,
                    ))
        val duty = min(2, person.effectiveDuty(seed, tick))
        val reaction = trade.activeReaction(person.id, tick)?.kind
        val candidates: ArrayList<WorkChoice> = ArrayList<WorkChoice>()
        var ownScore: Int? = null
        fun consider(job: Job, profession: Role) {
            val choice = workChoice(
                person, access, interests, profession, job, lacksMeal, returns,
                if (profession == own) duty else 0,
                trade.reactionWeight(reaction, job),
            )
            candidates.add(choice)
            if (profession == own) {
                val score = choice.score()
                ownScore = max(ownScore ?: score, score)
            }
        }
        for (profession in Role.PROFESSIONS) {
            val job = availableWork(profession, reaction)
            if (job != null) consider(job, profession)
            if (profession == Role.HAUL && trade.prefersOtherWork(reaction)) {
                val shipment = trade.transferJob(person, access)
                if (shipment != null) consider(shipment, profession)
            }
            if (
                (lacksMeal || returns) &&
                    person.cargo == 0 &&
                    (profession == Role.GATHER || profession == Role.FARM)
            ) {
                val harvest =
                    economy.harvestJob(
                        person,
                        access::distance,
                        { cell: Cell -> economy.harvestProfession(cell) == profession },
                    )
                if (harvest != null && harvest != job) {
                    consider(harvest, profession)
                }
            }
        }

        val minimumToDeviate = ownScore?.plus(requiredGap)
        var best: WorkChoice? = null
        val scores = ArrayList<String>()
        for (candidate in candidates) {
            val eligible = candidate.profession == own || minimumToDeviate == null ||
                candidate.score() >= minimumToDeviate
            val reactionScore = when {
                candidate.reactionPoints < 0 ->
                    " − ${checkNotNull(reaction).label.lowercase()} por el trueque ${-candidate.reactionPoints}"
                candidate.reactionPoints > 0 ->
                    " + ${checkNotNull(reaction).label.lowercase()} por el trueque ${candidate.reactionPoints}"
                else -> ""
            }
            val companyScore = when {
                candidate.company > 0 -> " + compañía de confianza 1"
                candidate.company < 0 -> " − compañía tensa 1"
                else -> ""
            }
            scores.add(
                (candidate.label() +
                    " · " +
                    candidate.score() +
                    " = interés " +
                    candidate.interest +
                    " + ideal del oficio " +
                    candidate.duty +
                    " + presión por comer " +
                    candidate.hunger +
                    (if (candidate.substitution > 0)
                        " + retorno de lo reprimido " + candidate.substitution
                    else "") +
                    reactionScore +
                    companyScore +
                    " · " +
                    candidate.experience +
                    " XP · ruta " +
                    Math.ceilDiv(candidate.distance, COLONIST_POINTS_PER_TICK) +
                    (if (eligible) "" else " · no supera el umbral para cambiar de oficio"))
            )
            if (!eligible) continue
            if (best == null || WorkChoice.ORDER.compare(candidate, best) < 0) best = candidate
        }
        if (best == null) return null
        val reason: JobReason
        if (own == Role.FREE) reason = JobReason.AVAILABLE_WORK
        else if (best.profession == own) reason = JobReason.OWN_PROFESSION
        else reason = if (ownScore == null) JobReason.HELPING else JobReason.PREFERRED_WORK
        var unconscious =
            ((if (lacksMeal) "Ello · exigencia de satisfacción alimentaria\n" else "") +
                "Superyó · ideal del oficio " +
                person.duty(seed) +
                " + culpa inconsciente " +
                person.mind.dutyGuilt(tick) +
                " · bonificación máxima 2")
        if (returns)
            unconscious +=
                ("\nRetorno de lo reprimido · el deseo de guardar comida para sí favorece " +
                    "recolectar para la colonia ante la escasez")
        val decision =
            MindState.Trace(
                tick,
                ("Hambre " +
                    person.hunger +
                    (if (lacksMeal) " · buscó una ración y no encontró" else "")),
                reaction?.workMotive.orEmpty(),
                unconscious,
                (scores.joinToString("\n") +
                    "\nOsadía " +
                    boldness +
                    " · umbral para otro oficio " +
                    (minimumToDeviate ?: 0) +
                    "\nDesempate · experiencia, distancia, orden de oficio"),
                "Eligió " + best.label() + ".",
            )
        var mind = person.mind.withTrace(Decision.WORK, decision)
        if (best.substitution > 0) mind = mind.pursueSubstitution(best.job.destination)
        return person.assign(best.job.withReason(reason)).withMind(mind)
    }

    private data class WorkChoice(
        val job: Job,
        val profession: Role,
        val interest: Int,
        val duty: Int,
        val hunger: Int,
        val substitution: Int,
        val reactionPoints: Int,
        val company: Int,
        val experience: Int,
        val distance: Int,
    ) {
        fun score(): Int {
            return interest + duty + hunger + substitution + reactionPoints + company
        }

        fun label(): String {
            val goal = checkNotNull(job.nextGoal())
            val action = if (job.action == Action.HARVEST) " · Comida" else ""
            return profession.label + action + " (" + goal.x + ", " + goal.y + ")"
        }

        companion object {
            val ORDER =
                compareByDescending(WorkChoice::score)
                    .thenByDescending(WorkChoice::experience)
                    .thenBy(WorkChoice::distance)
        }
    }

    private fun workChoice(
        person: Colonist,
        access: Routes,
        interests: MutableMap<Role, ProfessionInterest>,
        profession: Role,
        job: Job,
        lacksMeal: Boolean,
        returns: Boolean,
        duty: Int,
        reactionPoints: Int,
    ): WorkChoice {
        val hunger = if (lacksMeal && job.action == Action.HARVEST) 1 else 0
        val substitution =
            if (returns && job.action == Action.HARVEST && job.buildingId == 0L) 2 else 0
        return WorkChoice(
            job,
            profession,
            interests.get(profession)!!.ordinal,
            duty,
            hunger,
            substitution,
            reactionPoints,
            workCompany(person.id, job.destinationCell, profession),
            person.experienceIn(profession),
            access.distance(job.nextGoal()),
        )
    }

}
