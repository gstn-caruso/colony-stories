package com.colonystories.simulation.colony.education

import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.ColonyBuildings
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.ColonyNavigation
import com.colonystories.simulation.world.WorldCalendar

internal class ColonySchools(
    private val people: Map<Long, Colonist>,
    private val buildings: ColonyBuildings,
    private val navigation: ColonyNavigation,
    private val economy: Economy,
    private val schoolAge: (Long) -> Boolean,
    private val study: (Long) -> Unit,
) {
    fun plan(tick: Long, update: (Colonist, Colonist) -> Unit) {
        val students = people.values.filter { schoolAge(it.id) }
        if (students.isEmpty() && people.values.none { it.job.reason == JobReason.STUDYING || it.job.reason == JobReason.TEACHING }) return
        val clock = WorldCalendar.time(tick).hour
        val schools = if (students.isNotEmpty() && clock in 8 until 17) buildings.all.filter(::open) else emptyList()
        val teachersBySchool = people.values.filter { it.role == Role.TEACH && available(it) }.groupBy(Colonist::workplaceId)
        val assigned = mutableMapOf<Long, Long>()
        for (school in schools) {
            val destination = desk(school)
            val teacher = teachersBySchool[school.id].orEmpty()
                .map { it to navigation.routesFrom(it.position).distance(destination) }
                .filter { (_, distance) -> distance >= 0 }
                .minWithOrNull(compareBy<Pair<Colonist, Int>> { it.first.job.reason != JobReason.TEACHING }.thenBy { it.second })
                ?.first ?: continue
            assigned[school.id] = teacher.id
            val job = Job(Action.SHELTER, school.id, null, destination, 0, reason = JobReason.TEACHING)
            val outcome = if (teacher.position == destination) "Da clase en la escuela." else "Se dirige a la escuela para dar clase."
            update(teacher, educationalJob(teacher, job, tick, "Oficio de docencia", "Quiere enseñar a los menores.", outcome))
        }

        val classrooms = schools.filter { it.id in assigned }
        val attending = mutableSetOf<Long>()
        for (child in students) {
            if (!available(child)) continue
            val access = navigation.routesFrom(child.position)
            val choices = classrooms.flatMap { school ->
                buildings.layout(school.id).inside.drop(1).map { school.id to it }
            }.filter { (_, seat) -> access.distance(seat) >= 0 && !economy.reservedStand(child, seat) }
            val seat = choices.firstOrNull { (id, cell) -> child.job.buildingId == id && child.job.destination == cell }
                ?: choices.minByOrNull { (_, cell) -> access.distance(cell) }
            if (seat == null) {
                val waiting = if (classrooms.isEmpty()) "Espera el comienzo de las clases." else "Busca un asiento accesible."
                if (schools.isNotEmpty()) {
                    update(child, educationalJob(child, Job.IDLE, tick, "Quiere aprender", "Recuerda el horario de clases.", waiting))
                }
                continue
            }
            val job = Job(Action.SHELTER, seat.first, null, seat.second, 0, reason = JobReason.STUDYING)
            val teacher = people.getValue(assigned.getValue(seat.first))
            val desk = desk(buildings.requireSite(seat.first))
            val outcome = if (child.position == seat.second && teacher.position != desk) {
                "Espera a su docente en el aula."
            } else if (child.position == seat.second) {
                study(child.id)
                "Aprende en clase."
            } else "Camina a la escuela para asistir a clase."
            attending.add(child.id)
            update(child, educationalJob(child, job, tick, "Quiere aprender", "Recuerda el horario de clases.", outcome))
        }
        val teaching = assigned.values.toSet()
        for (person in people.values) {
            val job = person.job
            val paused = person.pausedJob
            if (job.reason == JobReason.TEACHING && person.id !in teaching ||
                job.reason == JobReason.STUDYING && person.id !in attending) {
                update(person, person.assign(Job.IDLE))
            } else if (paused.reason == JobReason.TEACHING || paused.reason == JobReason.STUDYING) {
                update(person, person.clearPausedJob())
            }
        }
    }

    private fun desk(school: Building): Cell = buildings.layout(school.id).inside.first()

    private fun open(site: Building): Boolean =
        site.type == BuildingType.SCHOOL && site.complete && site.condition > 0 && !buildings.isDismantling(site)

    private fun available(person: Colonist): Boolean =
        (person.job.action == Action.IDLE || person.job.action == Action.SHELTER) &&
            person.hunger < ColonySnapshot.HUNGER_CRITICAL &&
            person.fatigue < ColonySnapshot.FATIGUE_REST_THRESHOLD && person.health > 0 && person.cargo == 0

    private fun educationalJob(person: Colonist, job: Job, tick: Long, motive: String, memory: String, outcome: String): Colonist {
        val next = if (job == person.job) person else person.assign(job)
        if (person.mind.school?.outcome == outcome) return next
        val trace = MindState.Trace(tick, motive, memory, "", "Depende del horario, la comida y el descanso.", outcome)
        return next.withMind(next.mind.withTrace(MindState.Decision.SCHOOL, trace))
    }

    companion object {
        const val SCHOOL_START_AGE = 6
        const val TICKS_PER_LEARNING_POINT = WorldCalendar.TICKS_PER_DAY
        const val MAX_LEARNING_POINTS = 20
    }
}
