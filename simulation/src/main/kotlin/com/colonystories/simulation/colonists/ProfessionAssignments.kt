package com.colonystories.simulation.colonists

import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Role
import java.util.EnumMap

/** Mantiene los cupos de oficio y asigna las vacantes a partir de aptitud y acceso al trabajo. */
internal class ProfessionAssignments(
    initialLimits: Map<Role, Int>,
    private val people: MutableMap<Long, Colonist>,
    private val seed: Long,
    private val eligible: (Long) -> Boolean,
) {
    private val limits = EnumMap<Role, Int>(Role::class.java).apply { putAll(initialLimits) }
    val slots: Map<Role, Int> get() = limits
    val usesQuotas: Boolean get() = limits.isNotEmpty()

    fun setSlots(
        role: Role,
        slots: Int,
        distanceToWork: (Colonist, Role) -> Int,
    ): Boolean {
        require(role != Role.FREE && slots >= 0) { "Cupo de oficio inválido" }
        if (limits.isEmpty()) {
            // Start from the existing assignments when a player edits the first quota in an older
            // save.
            if (slots == occupiedSlots(role)) return false
            for (person in people.values) {
                if (person.role != Role.FREE && person.role != Role.REPAIR)
                    limits.merge(
                        person.role,
                        1,
                    ) { a: Int, b: Int ->
                        Integer.sum(a, b)
                    }
            }
        } else if (slots == limits.getOrDefault(role, 0)) {
            return false
        }
        if (slots == 0) limits.remove(role) else limits.put(role, slots)

        people.values
            .filter { it.role == role }
            .sortedByDescending { professionFit(it, role) }
            .drop(slots)
            .forEach { person -> people[person.id] = person.takeProfession(Role.FREE) }
        fillProfessionVacancies(distanceToWork)
        return true
    }

    private fun occupiedSlots(role: Role): Int = people.values.count { it.role == role }

    fun professionFit(person: Colonist, role: Role): Long {
        val interest = person.professionInterests(seed).get(role)!!
        return interest.ordinal + person.levelIn(role).toLong()
    }

    private data class ProfessionCandidate(
        val person: Colonist,
        val role: Role,
        val fit: Long,
        val distance: Int,
    ) {
        fun comesBefore(other: ProfessionCandidate?): Boolean {
            return other == null ||
                fit > other.fit ||
                (fit == other.fit && distance < other.distance)
        }
    }

    fun fillProfessionVacancies(distanceToWork: (Colonist, Role) -> Int) {
        while (true) {
            var best: ProfessionCandidate? = null
            for (entry in limits.entries) {
                val role: Role = entry.key
                if (occupiedSlots(role) >= entry.value) continue
                for (person in people.values) {
                    if (person.role != Role.FREE || !eligible(person.id)) continue
                    val distance = distanceToWork(person, role)
                    val candidate =
                        ProfessionCandidate(person, role, professionFit(person, role), distance)
                    if (candidate.comesBefore(best)) best = candidate
                }
            }
            if (best == null) return
            people.put(best.person.id, best.person.takeProfession(best.role))
        }
    }
}
