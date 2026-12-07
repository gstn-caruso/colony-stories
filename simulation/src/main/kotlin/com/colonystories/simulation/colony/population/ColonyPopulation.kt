package com.colonystories.simulation.colony.population

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Gender
import com.colonystories.simulation.colony.education.ColonySchools
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.population.Population.Household
import com.colonystories.simulation.colony.population.Population.Immigration
import com.colonystories.simulation.colony.population.Population.Resident
import com.colonystories.simulation.colony.social.ChronicleEntry.Milestone.Kind
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.ColonyNavigation
import com.colonystories.simulation.navigation.Routes
import com.colonystories.simulation.world.WorldCalendar
import java.time.LocalDate

internal class ColonyPopulation(
    initial: Population,
    initialTick: Long,
    private val seed: Long,
    private val people: Map<Long, Colonist>,
    private val navigation: ColonyNavigation,
    private val economy: Economy,
    private val border: () -> Sequence<Cell>,
    private val restPlaces: () -> List<RestPlace>,
    private val trust: (Long, Long) -> Int,
    private val allocateId: () -> Long,
    private val addResident: (Colonist) -> Unit,
    private val record: (Long, Kind, Long) -> Unit,
    private val familyDecision: (Long, Long, String, String, Long) -> Unit,
) {
    val deceased = initial.deceased.toMutableMap()
    private val histories = initial.histories.mapValues { it.value.toMutableList() }.toMutableMap()
    private val residents = initial.residents.toMutableMap()
    private val households = initial.households.toMutableMap()
    private var lastImmigrationWeek = initial.lastImmigrationWeek
    private var date = WorldCalendar.date(initialTick)
    private var day = WorldCalendar.dayIndex(initialTick)

    data class RestPlace(val cell: Cell, val access: List<Cell>, val ownerId: Long, val homeId: Long? = null)

    // ColonySnapshot freezes these maps and their nested lists at the snapshot boundary.
    fun snapshot(): Population = Population(lastImmigrationWeek, residents, households, deceased, histories)

    fun remember(id: Long, event: LifeEvent) { histories.getOrPut(id) { mutableListOf() }.add(event) }

    fun skipsPhysicalWork(id: Long, tick: Long): Boolean =
        (tick + id) % 4 == 0L && residents.getValue(id).ageOn(date) >= 65

    fun adult(id: Long): Boolean = residents[id]?.adultOn(date) ?: true

    fun infant(id: Long): Boolean = residents[id]?.infantOn(date) == true

    fun schoolAge(id: Long): Boolean = residents[id]?.let {
        !it.adultOn(date) && !date.isBefore(it.bornOn.plusYears(ColonySchools.SCHOOL_START_AGE.toLong()))
    } == true

    fun recordLesson(id: Long) {
        val resident = residents.getValue(id)
        residents[id] = resident.copy(lessonTicks = resident.lessonTicks + 1)
    }

    fun canFormHousehold(first: Long, second: Long): Boolean =
        first != second && first in people && second in people && adult(first) && adult(second) &&
            trust(first, second) >= TRUST_FOR_HOUSEHOLD && trust(second, first) >= TRUST_FOR_HOUSEHOLD &&
            Population(households = households, residents = residents, deceased = deceased).eligiblePartners(first, second)

    fun formHousehold(first: Long, second: Long, tick: Long): Boolean {
        if (!canFormHousehold(first, second)) return false
        val id = allocateId()
        households[id] = Household(minOf(first, second), maxOf(first, second))
        for ((person, partner) in listOf(first to second, second to first)) {
            remember(person, LifeEvent(date, LifeEvent.Kind.MARRIAGE, partner))
            val previous = households.entries.firstOrNull { (key, family) ->
                key != id && person in family.adults && family.homeId != null && family.adults.any(deceased::containsKey)
            }
            if (previous != null && households.getValue(id).homeId == null) {
                households[id] = households.getValue(id).copy(homeId = previous.value.homeId)
                households[previous.key] = previous.value.copy(homeId = null)
            }
        }
        if (tick > 0) tryConceive(id, tick)
        return true
    }

    private fun immigrationCheck(): Pair<Immigration, Cell?> {
        if (day / Population.DAYS_PER_ARRIVAL <= lastImmigrationWeek) return Immigration.WAITING to null
        val starts = if (people.isEmpty()) restPlaces().flatMap { it.access }.distinct() else people.values.map { it.position }
        var failure = Immigration.NO_ACCESS
        val offered = mutableSetOf<Cell>()
        for (start in starts) {
            val access = navigation.routesFrom(start)
            val entry = border().filter { access.distance(it) >= 0 }.minByOrNull(access::distance) ?: continue
            if (!offered.add(entry)) continue
            if (!hasRestPlaces(List(Population.IMMIGRANTS) { entry })) {
                if (failure == Immigration.NO_ACCESS) failure = Immigration.NO_BEDS
                continue
            }
            if (hasFood(navigation.routesFrom(entry), people.size + Population.IMMIGRANTS + pregnancies())) return Immigration.READY to entry
            failure = Immigration.NO_FOOD
        }
        return failure to null
    }

    fun immigration(): Immigration = immigrationCheck().first

    fun acceptImmigrants(tick: Long): Boolean {
        val entry = immigrationCheck().second ?: return false
        lastImmigrationWeek = day / Population.DAYS_PER_ARRIVAL
        repeat(Population.IMMIGRANTS) { index ->
            val id = allocateId()
            residents[id] = Resident(date.minusYears(24L + index), arrivedOn = date)
            addResident(newResident(id, entry))
            remember(id, LifeEvent(date, LifeEvent.Kind.ARRIVAL))
            record(tick, Kind.ARRIVAL, id)
        }
        return true
    }

    fun advanceDate(tick: Long, onFirstBirthday: (Long) -> Unit, onAdulthood: (Long, Int) -> Unit, onDeath: (Long) -> Unit): Boolean {
        val newDay = WorldCalendar.dayIndex(tick)
        if (day == newDay) {
            if (tick == 1L) households.keys.forEach { tryConceive(it, tick) }
            return false
        }
        val previous = date
        day = newDay
        date = WorldCalendar.date(tick)
        var newAdult = false
        for ((id, resident) in residents.toMap()) {
            val age = resident.ageOn(date)
            if (age >= LifeSpan.deathAge(seed, id)) {
                onDeath(id)
                newAdult = true
                continue
            }
            val stage = LifeStage.at(age)
            if (LifeStage.at(resident.ageOn(previous)) != stage) remember(id, LifeEvent(date, LifeEvent.Kind.STAGE, stage = stage))
            if (resident.infantOn(previous) && !resident.infantOn(date)) onFirstBirthday(id)
            if (!resident.adultOn(previous) && resident.adultOn(date)) {
                onAdulthood(id, resident.lessonTicks)
                record(tick, Kind.ADULTHOOD, id)
                newAdult = true
            }
        }
        val ordered = households.keys.sortedWith(compareByDescending<Long> { childrenAtHome(it).any { child -> !adult(child) } }.thenBy { it })
        for (id in ordered) {
            val household = ensureHome(id)
            if (household.dueOn == date) {
                val idOfChild = allocateId()
                val parent = household.adults.firstNotNullOf(people::get)
                val home = nursery(household) ?: parent.position
                residents[idOfChild] = Resident(date, householdId = id)
                households[id] = household.copy(dueOn = null)
                addResident(newResident(idOfChild, home))
                remember(idOfChild, LifeEvent(date, LifeEvent.Kind.BIRTH))
                for (parentId in household.adults) remember(parentId, LifeEvent(date, LifeEvent.Kind.CHILD, idOfChild))
                record(tick, Kind.BIRTH, idOfChild)
            } else if (household.dueOn == null) {
                tryConceive(id, tick)
            }
        }
        return newAdult
    }

    fun died(person: Colonist, military: Boolean, tick: Long) {
        val id = person.id
        val resident = residents.remove(id)!!
        deceased[id] = Deceased(person.name, person.gender, resident, person.experience, military, tick, person.position)
        remember(id, LifeEvent(date, LifeEvent.Kind.DEATH))
        for ((familyId, family) in households) {
            if (id !in family.adults) continue
            val partner = family.adults.first { it != id }
            if (partner !in deceased) remember(partner, LifeEvent(date, LifeEvent.Kind.WIDOWED, id))
            else households[familyId] = family.copy(dueOn = null, homeId = family.homeId.takeIf { childrenAtHome(familyId).isNotEmpty() })
        }
    }

    fun householdsWithInfants(): Sequence<Pair<List<Long>, Colonist>> = residents.asSequence()
        .filter { (_, resident) -> resident.infantOn(date) }
        .map { (id, resident) -> households[resident.householdId]?.adults.orEmpty() to people.getValue(id) }

    fun familyCanUse(personId: Long, homeId: Long): Boolean {
        val family = households.entries.firstOrNull { it.value.homeId == homeId } ?: return false
        return personId in family.value.adults || personId in childrenAtHome(family.key)
    }

    private fun childrenAtHome(householdId: Long): List<Long> {
        val family = households.getValue(householdId)
        val active = households.values.filter { it.adults.none(deceased::containsKey) }
        val partners = active.flatMap { it.adults }.toSet()
        val guardians = family.adults.filter { it !in deceased }
        return residents.filter { (id, resident) ->
            val origin = households[resident.householdId]
            val dependent = resident.householdId == householdId || (family in active && !resident.adultOn(date) &&
                origin != null && origin.adults.any { it in guardians })
            dependent && id !in partners
        }.entries.sortedWith(compareBy({ it.value.adultOn(date) }, { it.key }))
            .take(Population.FAMILY_PLACES - guardians.size).map { it.key }
    }

    fun releaseHome(homeId: Long) {
        households.replaceAll { _, family -> if (family.homeId == homeId) family.copy(homeId = null) else family }
    }

    private fun nursery(family: Household): Cell? = family.homeId?.let { id ->
        restPlaces().lastOrNull { it.homeId == id }?.cell
    }

    private fun ensureHome(id: Long): Household {
        val family = households.getValue(id)
        if (family.homeId != null) return family
        val dependents = childrenAtHome(id)
        val living = family.adults.mapNotNull(people::get)
        if (living.size < 2 && family.dueOn == null && dependents.none { !adult(it) }) return family
        if (living.any { guardian -> households.values.any { it != family && guardian.id in it.adults && it.adults.none(deceased::containsKey) } }) return family
        val access = (living + dependents.map(people::getValue)).map { navigation.routesFrom(it.position) }
        val claimedHomes = households.values.mapNotNullTo(mutableSetOf()) { it.homeId }
        val homeId = restPlaces().firstOrNull { place ->
            place.homeId != null && place.homeId !in claimedHomes &&
                access.all { it.distance(place.cell) >= 0 }
        }?.homeId ?: return family
        return family.copy(homeId = homeId).also { households[id] = it }
    }

    private fun tryConceive(id: Long, tick: Long) {
        val family = ensureHome(id)
        if (family.dueOn != null || family.adults.any { residents[it]?.ageOn(date) !in 18..44 }) return
        if (households.values.any { it.dueOn != null && it.adults.any(family.adults::contains) }) return
        val first = people.getValue(family.first)
        val second = people.getValue(family.second)
        val firstAccess = navigation.routesFrom(first.position)
        val secondAccess = navigation.routesFrom(second.position)
        val housing = nursery(family)
        val outcome = when {
            housing == null -> "Buscan una vivienda familiar disponible."
            trust(first.id, second.id) < TRUST_FOR_HOUSEHOLD || trust(second.id, first.id) < TRUST_FOR_HOUSEHOLD ->
                "Postergan tener un hijo mientras recuperan la confianza."
            firstAccess.distance(housing) < 0 || secondAccess.distance(housing) < 0 ->
                "Postergan tener un hijo porque falta acceso a la vivienda."
            !hasFood(firstAccess, people.size + pregnancies() + 1) ->
                "Quieren tener un hijo y esperan una ración de reserva por habitante."
            (childrenAtHome(id).size + 2 >= Population.FAMILY_PLACES || !hasRestPlaces(listOf(housing), family.homeId)) ->
                "Quieren tener un hijo y esperan una plaza de descanso adicional."
            else -> {
                households[id] = family.copy(dueOn = date.plusMonths(9))
                "Decidieron tener un hijo. Comenzó una gestación de nueve meses."
            }
        }
        val motive = if (housing == null) "Deseo de compartir una vivienda" else "Deseo de criar en su vivienda familiar"
        familyDecision(first.id, second.id, motive, outcome, tick)
        familyDecision(second.id, first.id, motive, outcome, tick)
    }

    private fun pregnancies(): Int = households.values.count { it.dueOn != null }

    private fun hasFood(access: Routes, needed: Int): Boolean {
        var remaining = needed
        for ((cell, pile) in economy.view().piles) {
            if (pile.resource != Resource.FOOD || access.distance(cell) < 0) continue
            remaining -= economy.availableUnits(cell, Resource.FOOD, 0)
            if (remaining <= 0) return true
        }
        return false
    }

    private fun hasRestPlaces(extraPositions: List<Cell>, extraHomeId: Long? = null): Boolean {
        val places = restPlaces()
        val residentsAndGuests = people.values.map { Triple(it.id, it.position, null) } +
            households.values.mapNotNull { family ->
                nursery(family)?.takeIf { family.dueOn != null }?.let { Triple(0L, it, family.homeId) }
            } +
            extraPositions.map { Triple(0L, it, extraHomeId) }
        if (places.size < residentsAndGuests.size) return false
        val occupants = IntArray(places.size) { -1 }
        val available = residentsAndGuests.map { (id, position, homeId) ->
            val routes = navigation.routesFrom(position)
            places.indices.filter { index ->
                val place = places[index]
                val privateAccess = place.homeId == null || homeId == place.homeId || familyCanUse(id, place.homeId)
                privateAccess && (place.ownerId == 0L || place.ownerId == id) &&
                    place.access.any { routes.distance(it) >= 0 }
            }
        }
        fun claim(person: Int, visited: BooleanArray): Boolean {
            for (place in available[person]) {
                if (visited[place]) continue
                visited[place] = true
                if (occupants[place] == -1 || claim(occupants[place], visited)) {
                    occupants[place] = person
                    return true
                }
            }
            return false
        }
        return available.indices.all { claim(it, BooleanArray(places.size)) }
    }

    private fun newResident(id: Long, cell: Cell): Colonist {
        val gender = Gender.forNewResident(id)
        val names = when (gender) {
            Gender.FEMININE -> listOf("Iara", "Inés", "Lucía", "Mara", "Olivia", "Vera")
            Gender.MASCULINE -> listOf("Elías", "Mateo", "Simón", "Nicolás", "Tobías")
            Gender.NON_BINARY -> listOf("Ariel", "Noel", "Cruz", "Alex")
        }
        val name = "${names[(id % names.size).toInt()]} $id"
        return Colonist(id, name, cell, Role.FREE, null, 0, Job.IDLE, 0, ColonySnapshot.MAX_HEALTH, Job.IDLE, gender = gender)
    }

    private companion object {
        const val TRUST_FOR_HOUSEHOLD = 2
    }
}
