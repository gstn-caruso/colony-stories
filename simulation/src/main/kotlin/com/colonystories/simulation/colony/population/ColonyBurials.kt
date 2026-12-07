package com.colonystories.simulation.colony.population

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.ColonyBuildings
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.ColonyNavigation
import com.colonystories.simulation.world.WorldCalendar

internal class ColonyBurials(
    private val population: ColonyPopulation,
    private val people: Map<Long, Colonist>,
    private val buildings: ColonyBuildings,
    private val navigation: ColonyNavigation,
    private val civilian: (Long) -> Boolean,
    private val update: (Colonist, Colonist) -> Unit,
) {
    private val dead get() = population.deceased
    private val transfers = dead.entries.mapNotNull { (id, person) -> person.carrier?.let { it to id } }.toMap().toMutableMap()

    fun occupied(cemetery: Long) = dead.values.any { it.grave?.cemetery == cemetery && it.buriedOn != null }

    fun close(cemetery: Long) {
        for (record in dead.values.filter { it.grave?.cemetery == cemetery }) {
            val person = people[record.carrier] ?: continue
            update(person, person.assign(Job.IDLE))
        }
    }

    fun release(carrier: Long) {
        val id = transfers.remove(carrier) ?: return
        dead[id] = dead.getValue(id).copy(grave = null, carrier = null, carrying = false)
    }

    fun moved(carrier: Long, position: Cell) {
        val id = transfers[carrier] ?: return
        val record = dead.getValue(id)
        if (record.carrying) dead[id] = record.copy(location = position)
    }

    private fun destination(grave: Grave) = buildings.layout(grave.cemetery).graveAccess(grave.slot)

    private data class Option(val carrier: Long, val pickup: Cell, val grave: Grave, val distance: Long)

    fun plan() {
        if (dead.isEmpty()) return
        for ((carrier, id) in transfers.toMap()) {
            val record = dead.getValue(id)
            val person = people.getValue(carrier)
            val goal = person.job.destination
            if (person.job.reason != JobReason.BURIAL || goal == null ||
                navigation.routesFrom(person.position).distance(goal) < 0 ||
                navigation.routesFrom(goal).distance(destination(checkNotNull(record.grave))) < 0) {
                release(carrier)
                if (person.job.reason == JobReason.BURIAL) update(person, person.assign(Job.IDLE))
            }
        }
        val pending = dead.entries.filter { it.value.grave == null }.sortedWith(compareBy({ it.value.deathTick }, { it.key }))
        if (pending.isEmpty()) return
        val reserved = dead.values.mapNotNull { it.grave }.toSet()
        val graves = buildings.all.filter { it.type == BuildingType.CEMETERY && it.complete && !buildings.isDismantling(it) }
            .flatMap { site -> (0..5).map { Grave(site.id, it) } }.filterNot(reserved::contains).toMutableList()
        for ((id, record) in pending) {
            if (graves.isEmpty()) break
            val pickups = if (navigation.passable(record.location)) listOf(record.location)
                else record.location.neighbors().filter(navigation::passable)
            val options = sequence {
                for (person in people.values) {
                    if (!civilian(person.id) || person.job.action !in listOf(Action.IDLE, Action.SHELTER) ||
                        person.job.reason == JobReason.TEACHING || person.cargo > 0 || person.hunger >= ColonySnapshot.HUNGER_CRITICAL ||
                        person.health == 0) continue
                    val fromCarrier = navigation.routesFrom(person.position)
                    for (pickup in pickups) {
                        val approach = fromCarrier.distance(pickup)
                        if (approach < 0) continue
                        val fromRemains = navigation.routesFrom(pickup)
                        for (grave in graves) {
                            val distance = fromRemains.distance(destination(grave))
                            if (distance >= 0) yield(Option(person.id, pickup, grave, approach.toLong() + distance))
                        }
                    }
                }
            }
            val best = options.minWithOrNull(compareBy({ it.distance }, { it.carrier }, { it.grave.cemetery }, { it.grave.slot }, { it.pickup })) ?: continue
            graves.remove(best.grave)
            dead[id] = record.copy(grave = best.grave, carrier = best.carrier)
            transfers[best.carrier] = id
            val person = people.getValue(best.carrier)
            update(person, person.assign(walkTo(best.pickup)))
        }
    }

    fun arrive(person: Colonist, tick: Long): Colonist {
        val id = transfers[person.id] ?: return person.assign(Job.IDLE)
        val record = dead.getValue(id)
        val grave = checkNotNull(record.grave)
        if (!record.carrying) {
            dead[id] = record.copy(location = person.position, carrying = true)
            return person.assign(walkTo(destination(grave)))
        }
        val date = WorldCalendar.date(tick)
        transfers.remove(person.id)
        dead[id] = record.copy(location = buildings.layout(grave.cemetery).blocked[grave.slot], carrier = null, carrying = false, buriedOn = date)
        population.remember(id, LifeEvent(date, LifeEvent.Kind.BURIAL))
        return person.assign(Job.IDLE)
    }

    private fun walkTo(cell: Cell) = Job(Action.MOVE, 0, null, cell, 0, reason = JobReason.BURIAL)
}
