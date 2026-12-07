package com.colonystories.simulation.colony.population

import com.colonystories.simulation.colony.social.ChronicleEntry.Milestone
import com.colonystories.simulation.world.WorldCalendar
import java.time.LocalDate

/** Living households, ancestry and permanent personal histories. */
data class Population(
    val lastImmigrationWeek: Long = 0,
    val residents: Map<Long, Resident> = emptyMap(),
    val households: Map<Long, Household> = emptyMap(),
    val deceased: Map<Long, Deceased> = emptyMap(),
    val histories: Map<Long, List<LifeEvent>> = emptyMap(),
) {
    data class Resident(
        val bornOn: LocalDate,
        val arrivedOn: LocalDate? = null,
        val householdId: Long? = null,
        val lessonTicks: Int = 0,
    ) {
        init { require(lessonTicks >= 0) }

        fun ageOn(date: LocalDate): Int {
            val years = date.year - bornOn.year
            return if (date < bornOn.plusYears(years.toLong())) years - 1 else years
        }

        fun adultOn(date: LocalDate): Boolean = !date.isBefore(bornOn.plusYears(18))
        fun infantOn(date: LocalDate): Boolean = date.isBefore(bornOn.plusYears(1))
    }

    data class Household(
        val first: Long,
        val second: Long,
        val homeId: Long? = null,
        val dueOn: LocalDate? = null,
    ) {
        val adults: List<Long> get() = listOf(first, second)
        init {
            require(first > 0 && first < second && (homeId == null || homeId > 0)) { "Hogar inválido" }
        }
    }

    fun adult(id: Long, date: LocalDate): Boolean = residents[id]?.adultOn(date) ?: true

    fun eligiblePartners(first: Long, second: Long): Boolean {
        if (first == second || households.values.any { it.adults.none(deceased::containsKey) && (first in it.adults || second in it.adults) }) return false
        val firstParents = parents(first)
        val secondParents = parents(second)
        val firstGrandparents = firstParents.flatMap(::parents)
        val secondGrandparents = secondParents.flatMap(::parents)
        return first !in secondParents && second !in firstParents &&
            first !in secondGrandparents && second !in firstGrandparents &&
            firstParents.none { it in secondParents || it in secondGrandparents } &&
            secondParents.none { it in firstGrandparents } &&
            firstGrandparents.none { it in secondGrandparents }
    }

    private fun parents(id: Long): List<Long> = (residents[id] ?: deceased[id]?.resident)?.householdId?.let(households::get)?.adults.orEmpty()

    internal fun withFoundingDates(ids: List<Long>, date: LocalDate, seed: Long, milestones: List<Milestone>): Population {
        if (ids.all { it in histories && it in residents }) return this
        val dated = residents.toMutableMap()
        val events = histories.toMutableMap()
        for (id in ids) {
            val known = milestones.filter { it.actorId == id }.associate { it.kind to WorldCalendar.date(it.tick) }
            val resident = dated.getOrPut(id) {
                Resident(known[Milestone.Kind.BIRTH] ?: date.minusYears(LifeSpan.founderAge(seed, id).toLong()), arrivedOn = known[Milestone.Kind.ARRIVAL])
            }
            if (id in events) continue
            val history = mutableListOf<LifeEvent>()
            val bornHere = resident.householdId != null || Milestone.Kind.BIRTH in known
            val arrival = resident.arrivedOn ?: known[Milestone.Kind.ARRIVAL] ?: WorldCalendar.date(0).takeIf { date == it }
            val start = if (bornHere) resident.bornOn else arrival
            history.add(LifeEvent(start, if (bornHere) LifeEvent.Kind.BIRTH else LifeEvent.Kind.ARRIVAL))
            for (stage in LifeStage.entries.drop(1)) {
                val birthday = resident.bornOn.plusYears(stage.from.toLong())
                val recorded = if (stage == LifeStage.ADULT) known[Milestone.Kind.ADULTHOOD] else null
                if (recorded != null || start != null && birthday in start..date) {
                    history.add(LifeEvent(recorded ?: birthday, LifeEvent.Kind.STAGE, stage = stage))
                }
            }
            for ((familyId, family) in households) {
                if (id !in family.adults) continue
                history.add(LifeEvent(null, LifeEvent.Kind.MARRIAGE, family.adults.first { it != id }))
                residents.filterValues { it.householdId == familyId }.forEach { (child, details) ->
                    history.add(LifeEvent(details.bornOn, LifeEvent.Kind.CHILD, child))
                }
            }
            events[id] = history.sortedBy { it.date }
        }
        return copy(residents = dated, histories = events)
    }

    enum class Immigration(val label: String) {
        WAITING("La próxima oferta llega al comenzar otra semana."),
        NO_ACCESS("Falta un paso desde el borde hasta la colonia."),
        NO_BEDS("Faltan plazas de descanso accesibles."),
        NO_FOOD("Falta una ración de reserva por habitante, contando a los recién llegados."),
        READY("Dos inmigrantes adultos esperan una respuesta."),
    }

    companion object {
        const val FAMILY_PLACES = 5
        const val IMMIGRANTS = 2
        const val DAYS_PER_ARRIVAL = 7
    }
}
