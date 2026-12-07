package com.colonystories.simulation.colony.army

import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.army.Army.Duty
import com.colonystories.simulation.colony.army.Army.Recruit
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.ColonyBuildings
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.trade.TradeConflict.Raid
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.ColonyNavigation

internal class ColonyArmy(
    initial: Army,
    private val people: Map<Long, Colonist>,
    private val buildings: ColonyBuildings,
    private val economy: Economy,
    private val navigation: ColonyNavigation,
    private val seed: Long,
    private val skipsPhysicalWork: (Long, Long) -> Boolean,
) {
    private val recruits = initial.recruits.toSortedMap()
    private var yard = initial.yard
    private var postId = initial.postId

    fun snapshot(): Army = Army(yard, postId, recruits.toMap())

    fun enlisted(id: Long): Boolean = id in recruits

    fun enlist(id: Long): Boolean = recruits.putIfAbsent(id, Recruit()) == null

    fun discharge(id: Long): Boolean = recruits.remove(id) != null

    fun designateYard(cell: Cell): Boolean {
        if (cell == yard || !usableYard(cell) ||
            people.values.none { navigation.routesFrom(it.position).distance(cell) >= 0 }
        ) return false
        yard = cell
        return true
    }

    private fun usableYard(cell: Cell): Boolean =
        navigation.passable(cell) && buildings.buildingAt(cell) == null && !buildings.dismantlingAt(cell)

    fun defend(post: Long): Boolean {
        val site = buildings[post] ?: return false
        if (postId == post || site.type != BuildingType.TRADE_POST || !site.complete || buildings.isDismantling(site)) return false
        postId = post
        return true
    }

    fun postRemoved(id: Long) {
        if (postId == id) postId = null
    }

    fun assignedPost(): Long? = postId

    fun assignedTo(id: Long): Boolean = postId == id

    fun inPosition(id: Long): Int {
        if (!assignedTo(id)) return 0
        val stands = guardStands()
        return recruits.keys.mapNotNull { recruitId ->
            people.getValue(recruitId).takeIf { onGuard(it, stands) }?.position
        }.distinct().size
    }

    fun duties(raid: Raid?): Map<Long, Duty> {
        val stands = guardStands()
        return recruits.mapValues { (id, recruit) ->
            val person = people.getValue(id)
            val pause = pause(person)
            when {
                pause != null -> pause
                recruit.trained && (raid == null || raid.postId != postId) -> Duty.READY
                recruit.trained && onGuard(person, stands) -> Duty.ON_GUARD
                recruit.trained && person.job.reason == JobReason.MILITARY_DEFENSE -> Duty.TO_POST
                recruit.trained -> Duty.BLOCKED
                yard == null -> Duty.NO_YARD
                !yardReachable(person, checkNotNull(yard)) -> Duty.BLOCKED
                !recruit.equipped && woodFor(person).sumOf { it.second } < Army.EQUIPMENT_WOOD -> Duty.NO_EQUIPMENT
                person.position != yard -> Duty.TO_YARD
                else -> Duty.TRAINING
            }
        }
    }

    fun plan(tick: Long, raid: Raid?, update: (Colonist, Colonist) -> Unit) {
        if (recruits.isEmpty()) return
        val mobilized = raid != null && raid.postId == postId
        val stands = if (mobilized) guardStands() else emptyList()
        val used = mutableSetOf<Cell>()
        val peopleOnDuty = recruits.keys.map(people::getValue).sortedWith(
            compareByDescending<Colonist> { onGuard(it, stands) }
                .thenByDescending { it.effectiveDuty(seed, tick) }
                .thenBy { it.id },
        )
        for (person in peopleOnDuty) {
            val recruit = recruits.getValue(person.id)
            val pause = pause(person)
            val next = when {
                pause != null -> describe(person.clearMilitaryJob(), pause, tick)
                recruit.trained && mobilized -> assignGuard(person, stands, used, tick)
                recruit.trained -> describe(person.clearMilitaryJob(), Duty.READY, tick)
                else -> train(person, recruit, tick)
            }
            if (next != person) update(person, next)
        }
    }

    private fun train(person: Colonist, original: Recruit, tick: Long): Colonist {
        val yard = yard ?: return describe(person.clearMilitaryJob(), Duty.NO_YARD, tick)
        if (!yardReachable(person, yard)) return describe(person.clearMilitaryJob(), Duty.BLOCKED, tick)
        var recruit = original
        if (!recruit.equipped) {
            val supplies = woodFor(person)
            if (supplies.sumOf { it.second } < Army.EQUIPMENT_WOOD) {
                return describe(person.clearMilitaryJob(), Duty.NO_EQUIPMENT, tick)
            }
            var remaining = Army.EQUIPMENT_WOOD
            for ((cell, available) in supplies) {
                val used = minOf(remaining, available)
                economy.takeUnits(cell, used, carrying = false)
                remaining -= used
                if (remaining == 0) break
            }
            recruit = recruit.copy(equipped = true)
            recruits[person.id] = recruit
        }
        if (person.position != yard) {
            return describe(person.assign(Job(Action.MOVE, 0, null, yard, 0, reason = JobReason.MILITARY_TRAINING)), Duty.TO_YARD, tick)
        }
        if (skipsPhysicalWork(person.id, tick)) return describe(person.clearMilitaryJob(), Duty.TRAINING, tick)
        val practiced = recruit.copy(practiceTicks = recruit.practiceTicks + 1)
        recruits[person.id] = practiced
        return describe(person.clearMilitaryJob(), if (practiced.trained) Duty.READY else Duty.TRAINING, tick)
    }

    private fun woodFor(person: Colonist): List<Pair<Cell, Int>> {
        val access = navigation.routesFrom(person.position)
        val cells = economy.view().stockpiles.keys + buildings.depots().flatMap { buildings.layout(it.id).inside }.toList()
        return cells.filter { access.distance(it) >= 0 }
            .sortedWith(compareBy<Cell>(access::distance).thenBy { it })
            .mapNotNull { cell ->
                val available = economy.availableUnits(cell, Resource.WOOD, person.id)
                if (available > 0) cell to available else null
            }
    }

    private fun yardReachable(person: Colonist, cell: Cell): Boolean =
        usableYard(cell) && navigation.routesFrom(person.position).distance(cell) >= 0

    private fun guardStands(): List<Cell> {
        val post = postId?.let(buildings::get)?.takeUnless(buildings::isDismantling) ?: return emptyList()
        return post.origin.neighbors().filter(navigation::passable)
    }

    private fun assignGuard(person: Colonist, stands: List<Cell>, used: MutableSet<Cell>, tick: Long): Colonist {
        val access = navigation.routesFrom(person.position)
        val available = stands.filter { it !in used && access.distance(it) >= 0 }
        val retained = person.job.destination?.takeIf { person.job.reason == JobReason.MILITARY_DEFENSE && it in available }
        val stand = when {
            person.position in available -> person.position
            retained != null -> retained
            else -> available.minByOrNull(access::distance)
        } ?: return describe(person.clearMilitaryJob(), Duty.BLOCKED, tick)
        used.add(stand)
        val job = Job(Action.MOVE, 0, null, stand, 0, reason = JobReason.MILITARY_DEFENSE)
        return describe(person.assign(job), if (person.position == stand) Duty.ON_GUARD else Duty.TO_POST, tick)
    }

    fun intercept(raid: Raid, tick: Long, strikeInterval: Long, update: (Colonist, Colonist) -> Unit): Boolean {
        if (!assignedTo(raid.postId)) return false
        val entered = checkNotNull(raid.enteredAt)
        val round = (tick - entered) / strikeInterval
        val stands = guardStands()
        val defender = recruits.keys.asSequence().map(people::getValue)
            .filter { onGuard(it, stands) }
            .filter { person ->
                val previous = recruits.getValue(person.id).lastInterceptAt
                previous == null || previous < entered || (previous - entered) / strikeInterval != round
            }
            .maxWithOrNull(compareBy<Colonist> { it.effectiveDuty(seed, tick) }.thenByDescending { it.id }) ?: return false
        recruits[defender.id] = recruits.getValue(defender.id).copy(lastInterceptAt = tick)
        update(defender, describe(defender, Duty.ON_GUARD, tick, "Interceptó a un atacante antes de que golpeara el puesto."))
        return true
    }

    private fun onGuard(person: Colonist, stands: List<Cell>): Boolean =
        person.job.reason == JobReason.MILITARY_DEFENSE && person.job.destination == person.position &&
            person.position in stands && pause(person) == null

    private fun pause(person: Colonist): Duty? = when {
        person.job.reason == JobReason.INFANT_CARE -> Duty.CARE
        person.health == 0 -> Duty.WEAK
        person.job.action == Action.EAT || person.hunger >= ColonySnapshot.HUNGER_CRITICAL -> Duty.HUNGRY
        person.job.action == Action.REST || person.fatigue >= ColonySnapshot.FATIGUE_REST_THRESHOLD -> Duty.RESTING
        person.job.action == Action.MOVE && person.job.reason == JobReason.CLEAR_PATH -> Duty.BLOCKED
        person.job.reason.isEmergencyHarvest() -> Duty.HUNGRY
        else -> null
    }

    private fun Colonist.clearMilitaryJob(): Colonist = when {
        job.reason == JobReason.MILITARY_TRAINING || job.reason == JobReason.MILITARY_DEFENSE -> assign(Job.IDLE)
        pausedJob.reason == JobReason.MILITARY_TRAINING || pausedJob.reason == JobReason.MILITARY_DEFENSE -> clearPausedJob()
        else -> this
    }

    private fun describe(person: Colonist, duty: Duty, tick: Long, outcome: String = duty.label): Colonist {
        val prior = person.mind.army
        if (prior?.conscious == duty.label && outcome == duty.label) return person
        val trace = MindState.Trace(
            tick, duty.label, "Compromiso con la guarnición", "Ideal del deber ${person.effectiveDuty(seed, tick)}",
            "Hambre ${person.hunger} · cansancio ${person.fatigue}", outcome,
        )
        return person.withMind(person.mind.withTrace(MindState.Decision.ARMY, trace))
    }
}
