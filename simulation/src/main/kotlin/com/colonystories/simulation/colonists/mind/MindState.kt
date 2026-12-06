package com.colonystories.simulation.colonists.mind

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldCalendar
import java.util.ArrayList
import java.util.List.copyOf as immutableList
import kotlin.math.min

/** The contents a colonist can recall, learned ideals, and the latest decisions. */
@ConsistentCopyVisibility
data class MindState
private constructor(
    val food: List<FoodMemory>,
    val duty: Duty,
    val solidarityGuiltTick: Long,
    val keptMealTick: Long,
    val ration: Trace?,
    val work: Trace?,
    val rest: Trace?,
    val dynamics: Dynamics = Dynamics.EMPTY,
    val family: Trace? = null,
    val army: Trace? = null,
    val school: Trace? = null,
) {
    /** Identified trait and the fate of the representation of keeping food for oneself. */
    data class Dynamics(
        val repressionTick: Long,
        val substitutionTarget: Cell?,
        val identificationFigure: Long,
        val identificationTick: Long,
    ) {
        fun isRepressed(tick: Long): Boolean {
            return repressionTick in 1..<tick
        }

        init {
            require(
                !(repressionTick < 0 ||
                    (repressionTick == 0L && substitutionTarget != null) ||
                    identificationFigure < 0 ||
                    identificationTick < 0 ||
                    (identificationFigure == 0L) != (identificationTick == 0L))
            ) {
                "Conflicto o identificación inválidos"
            }
        }

        companion object {
            val EMPTY: Dynamics = Dynamics(0, null, 0, 0)
        }
    }

    data class FoodMemory(val cell: Cell, val seenTick: Long) {
        init {

            require(seenTick >= 1) { "Recuerdo sin momento de observación" }
        }
    }

    data class Duty(
        val gains: Int,
        val postponed: Job,
        val learned: Boolean,
        val resting: Boolean,
        val guiltTick: Long,
    ) {
        fun matches(job: Job): Boolean {
            if (postponed.action == ColonySnapshot.Action.IDLE) return false
            if (postponed == job) return true
            return postponed.action == ColonySnapshot.Action.PICK_UP &&
                job.action == ColonySnapshot.Action.DELIVER &&
                postponed.buildingId == job.buildingId &&
                postponed.destination == job.destination &&
                postponed.resource == job.resource &&
                postponed.units == job.units &&
                postponed.reason == job.reason
        }

        init {

            require(
                !(gains !in 0..2 ||
                    guiltTick < 0 ||
                    (postponed.action != ColonySnapshot.Action.IDLE &&
                        postponed.reason != JobReason.OWN_PROFESSION))
            ) {
                "Estado inválido del ideal del oficio"
            }
        }

        companion object {
            val EMPTY = Duty(0, Job.IDLE, false, false, 0)
        }
    }

    enum class Decision {
        RATION,
        WORK,
        REST,
        FAMILY,
        ARMY,
        SCHOOL,
    }

    data class Trace(
        val tick: Long,
        val conscious: String,
        val preconscious: String,
        val unconscious: String,
        val calculation: String,
        val outcome: String,
    ) {
        fun withOutcome(event: String): Trace {
            return copy(outcome = "$outcome\n$event")
        }

        init {
            require(tick >= 1) { "Decisión sin momento" }
        }
    }

    fun observeFood(visible: List<Cell>, position: Cell, tick: Long): MindState {
        val observations: ArrayList<FoodMemory> = ArrayList<FoodMemory>(FOOD_MEMORY_LIMIT)
        for (cell in visible) observations.add(FoodMemory(cell, tick))
        for (memory in food) {
            if (observations.size == FOOD_MEMORY_LIMIT) break
            if (
                withinDay(memory.seenTick, tick) &&
                    position.distanceTo(memory.cell) > PERCEPTION_RADIUS
            ) {
                observations.add(memory)
            }
        }
        if (observations == food) return this
        return copy(food = immutableList(observations))
    }

    fun solidarityGuilt(tick: Long): Int {
        return if (withinDay(solidarityGuiltTick, tick)) 1 else 0
    }

    fun dutyGuilt(tick: Long): Int {
        return if (withinDay(duty.guiltTick, tick)) 1 else 0
    }

    fun withTrace(decision: Decision, trace: Trace?): MindState {
        return when (decision) {
            Decision.RATION -> copy(ration = trace)
            Decision.WORK -> copy(work = trace)
            Decision.REST -> copy(rest = trace)
            Decision.FAMILY -> copy(family = trace)
            Decision.ARMY -> copy(army = trace)
            Decision.SCHOOL -> copy(school = trace)
        }
    }

    fun note(decision: Decision, event: String): MindState {
        val trace =
            when (decision) {
                Decision.RATION -> ration
                Decision.WORK -> work
                Decision.REST -> rest
                Decision.FAMILY -> family
                Decision.ARMY -> army
                Decision.SCHOOL -> school
            }
        return if (trace == null) this else withTrace(decision, trace.withOutcome(event))
    }

    fun reserveOwnRation(tick: Long): MindState {
        return copy(keptMealTick = tick)
    }

    fun settleOwnRation(ate: Boolean, otherHungrier: Boolean, tick: Long): MindState {
        if (keptMealTick == 0L) return this
        val guilt = if (ate && otherHungrier) tick else solidarityGuiltTick
        val outcome =
            if (ate)
                (if (otherHungrier)
                    "Comió la ración. Aumentó la culpa ligada al ideal de compartir."
                else "Comió la ración.")
            else "Perdió la reserva de comida."
        return copy(solidarityGuiltTick = guilt, keptMealTick = 0).note(Decision.RATION, outcome)
    }

    fun resolveShare(ate: Boolean): MindState {
        val guilt = if (ate) 0 else solidarityGuiltTick
        return copy(solidarityGuiltTick = guilt)
            .note(
                Decision.RATION,
                if (ate) "La otra persona comió. Se reforzó el ideal de compartir."
                else "Se canceló la cesión.",
            )
    }

    fun postpone(job: Job): MindState {
        if (duty.matches(job)) return this
        return copy(duty = duty.copy(postponed = job))
    }

    fun beginRest(leftCommitment: Boolean, tick: Long): MindState {
        if (duty.resting) return this
        val guilt = if (leftCommitment) tick else duty.guiltTick
        val outcome =
            if (leftCommitment) "Empezó a descansar. El trabajo pendiente despertó culpa."
            else "Empezó a descansar."
        return copy(duty = duty.copy(postponed = Job.IDLE, resting = true, guiltTick = guilt))
            .note(
                Decision.REST,
                outcome,
            )
    }

    fun leaveRest(recovered: Boolean): MindState {
        if (!duty.resting && !recovered) return this
        if (recovered) {
            return copy(duty = duty.copy(postponed = Job.IDLE, learned = false, resting = false))
                .note(Decision.REST, "Se recuperó y terminó el descanso.")
        }
        return copy(duty = duty.copy(resting = false))
            .note(Decision.REST, "Interrumpió el descanso.")
    }

    fun completeWork(job: Job, initialDuty: Int): MindState {
        if (!duty.matches(job)) {
            if (duty.guiltTick == 0L || job.reason != JobReason.OWN_PROFESSION) return this
            return copy(duty = duty.copy(guiltTick = 0))
                .note(Decision.REST, "Cumplir con su oficio alivió la culpa.")
        }
        val gains = if (duty.learned) duty.gains else min(3 - initialDuty, duty.gains + 1)
        val outcome =
            if (gains > duty.gains)
                "Terminó el trabajo. Se reforzó el ideal de cumplir con su oficio."
            else "Terminó el trabajo por el que había postergado el descanso."
        return copy(
                duty = duty.copy(gains = gains, postponed = Job.IDLE, learned = true, guiltTick = 0)
            )
            .note(Decision.REST, outcome)
    }

    fun abandonWork(): MindState {
        if (duty.postponed.action == ColonySnapshot.Action.IDLE) return this
        return copy(duty = duty.copy(postponed = Job.IDLE))
            .note(Decision.REST, "El trabajo comprometido dejó de estar disponible.")
    }

    fun withRepressedWish(tick: Long): MindState {
        if (dynamics.repressionTick != 0L) return this
        return copy(dynamics = dynamics.copy(repressionTick = tick, substitutionTarget = null))
            .note(Decision.RATION, "El yo reprimió la representación de guardar la ración para sí.")
    }

    fun withIdentification(figure: Long, tick: Long): MindState {
        return copy(
            dynamics = dynamics.copy(identificationFigure = figure, identificationTick = tick)
        )
    }

    fun pursueSubstitution(target: Cell?): MindState {
        return copy(dynamics = dynamics.copy(substitutionTarget = target))
    }

    fun isSubstitute(job: Job): Boolean {
        return dynamics.substitutionTarget != null &&
            job.action == ColonySnapshot.Action.HARVEST &&
            job.buildingId == 0L &&
            job.reason != JobReason.EMERGENCY_HARVEST &&
            dynamics.substitutionTarget == job.destination
    }

    fun finishSubstitution(target: Cell): MindState {
        if (target != dynamics.substitutionTarget) return this
        return copy(dynamics = dynamics.copy(repressionTick = 0, substitutionTarget = null))
            .note(Decision.WORK, "La recolección dio una salida sustitutiva al deseo reprimido.")
    }

    fun abandonSubstitution(): MindState {
        return pursueSubstitution(null)
    }

    init {
        require(
            food.size <= FOOD_MEMORY_LIMIT &&
                solidarityGuiltTick >= 0 &&
                keptMealTick >= 0 &&
                food.map(FoodMemory::cell).distinct().size == food.size
        ) {
            "Estado mental inválido"
        }
    }

    companion object {
        operator fun invoke(
            food: List<FoodMemory>,
            duty: Duty,
            solidarityGuiltTick: Long,
            keptMealTick: Long,
            ration: Trace?,
            work: Trace?,
            rest: Trace?,
            dynamics: Dynamics = Dynamics.EMPTY,
            family: Trace? = null,
            army: Trace? = null,
            school: Trace? = null,
        ): MindState =
            MindState(
                immutableList(food),
                duty,
                solidarityGuiltTick,
                keptMealTick,
                ration,
                work,
                rest,
                dynamics,
                family,
                army,
                school,
            )

        const val FOOD_MEMORY_LIMIT: Int = 4
        const val PERCEPTION_RADIUS: Int = 6
        val EMPTY: MindState =
            MindState(emptyList(), Duty.EMPTY, 0, 0, null, null, null, Dynamics.EMPTY)

        private fun withinDay(eventTick: Long, tick: Long): Boolean {
            return eventTick > 0 && tick - eventTick < WorldCalendar.TICKS_PER_DAY
        }
    }
}
