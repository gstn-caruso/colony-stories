package com.colonystories.simulation.colony.population

import java.time.LocalDate

/** Founders from older saves have no recorded dates and are already adults. */
data class Population(
    val lastImmigrationWeek: Long = 0,
    val residents: Map<Long, Resident> = emptyMap(),
    val households: Map<Long, Household> = emptyMap(),
) {
    data class Resident(
        val bornOn: LocalDate,
        val arrivedOn: LocalDate? = null,
        val householdId: Long? = null,
        val lessonTicks: Int = 0,
    ) {
        init { require(lessonTicks >= 0) }

        fun adultOn(date: LocalDate): Boolean = !date.isBefore(bornOn.plusYears(18))
        fun infantOn(date: LocalDate): Boolean = householdId != null && date.isBefore(bornOn.plusYears(1))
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
        if (first == second || households.values.any { first in it.adults || second in it.adults }) return false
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

    private fun parents(id: Long): List<Long> = residents[id]?.householdId?.let(households::get)?.adults.orEmpty()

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
