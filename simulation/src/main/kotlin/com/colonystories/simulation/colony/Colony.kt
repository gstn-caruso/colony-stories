package com.colonystories.simulation.colony

import com.colonystories.simulation.animals.Flock
import com.colonystories.simulation.animals.HenNavigation
import com.colonystories.simulation.animals.HenSnapshot
import com.colonystories.simulation.colonists.ProfessionAssignments
import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.RationDecision.Evaluation
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colonists.mind.MindState.Decision
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.DoorState
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.ColonySnapshot.PendingReturn
import com.colonystories.simulation.colony.ColonySnapshot.ProfessionInterest
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.army.Army
import com.colonystories.simulation.colony.army.ColonyArmy
import com.colonystories.simulation.colony.education.ColonySchools
import com.colonystories.simulation.colony.population.ColonyPopulation
import com.colonystories.simulation.colony.population.Population
import com.colonystories.simulation.colony.population.ColonyBurials
import com.colonystories.simulation.colony.social.ChronicleEntry.Milestone
import com.colonystories.simulation.colony.social.ColonySocial
import com.colonystories.simulation.colony.social.Relationship.FoodGesture
import com.colonystories.simulation.colony.work.WorkReservations
import com.colonystories.simulation.colony.work.WorkSelection
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.ColonyBuildings
import com.colonystories.simulation.construction.ConstructionPlanning
import com.colonystories.simulation.construction.RoomPlan
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.StockPriority
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.trade.ColonyTrade
import com.colonystories.simulation.economy.trade.ColonyRaid
import com.colonystories.simulation.economy.trade.NeighborInventory
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradeLoad
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.economy.trade.TradeRestriction
import com.colonystories.simulation.economy.trade.TradeTerms
import com.colonystories.simulation.economy.trade.TradeVoteBlocker
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.navigation.ColonyNavigation
import com.colonystories.simulation.navigation.NavigationSnapshot.Companion.COLONIST_POINTS_PER_TICK
import com.colonystories.simulation.navigation.Navigator
import com.colonystories.simulation.navigation.Routes
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldCalendar.Day
import java.util.ArrayList
import java.util.EnumMap
import java.util.HashSet
import java.util.List.copyOf as immutableList
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Coordina las designaciones, las decisiones de los habitantes y la ejecución de cada tick. */
class Colony
internal constructor(
    private val map: WorldMap,
    private val seed: Long,
    state: ColonySnapshot,
    val catalog: ContentCatalog,
    private var currentTick: Long,
    private val reserveIds: (Int) -> Long,
) {
    private val reservations = WorkReservations()
    private val economy: Economy
    private val construction: ConstructionPlanning
    private val flock: Flock
    private val buildings = ColonyBuildings(state, map.width, map.height)
    private val people = TreeMap<Long, Colonist>()
    private val population: ColonyPopulation
    private val burials: ColonyBurials
    private val army: ColonyArmy
    private val schools: ColonySchools
    private val professions = ProfessionAssignments(state.professionSlots, people, seed, ::canWork)
    private val pendingReturns: MutableList<PendingReturn> = ArrayList<PendingReturn>()
    private val henDangers = mutableListOf<Flock.Danger>()
    private var minimumEntryCost = minimumColonistEntryCost()
    private val navigation = ColonyNavigation(
        map.width, map.height, ::colonistEntryCost, buildings::isBedFoot, map::trailDistances, { minimumEntryCost },
    )
    private val social = ColonySocial(state, seed, ::withinTwoWalkableSteps)
    private val trade: ColonyTrade
    private val workSelection: WorkSelection

    init {
        economy =
            Economy(
                state,
                map.width,
                map.height,
                people.values,
                buildings,
                catalog,
                reservations,
                ::allocateStackId,
            )
        population = ColonyPopulation(
            state.population, currentTick, seed, people, navigation, economy, ::borderCells, ::restPlaces,
            social::trust, ::allocateStackId, ::addResident, ::recordMilestone, ::familyDecision,
        )
        army = ColonyArmy(state.army, people, buildings, economy, navigation, seed, population::skipsPhysicalWork)
        burials = ColonyBurials(population, people, buildings, navigation, ::canWork, ::applyJob)
        schools = ColonySchools(people, buildings, navigation, economy, population::schoolAge, population::recordLesson)
        val raid = ColonyRaid(map.width, map.height, ::walkable, buildings)
        trade = ColonyTrade(state, buildings, economy, navigation, reservations, raid, catalog.items.getValue(Resource.WOOD).stackLimit)
        workSelection = WorkSelection(seed, economy, trade)
        construction = ConstructionPlanning(map, catalog, buildings, economy.view(), people.values, ::anyoneCanReach)
        for (person in state.colonists) {
            people.put(person.id, person)
            reservations.replace(person.id, person.job.reservation())
            navigation.restore(person.id, state.navigation[person.id])
        }
        pendingReturns.addAll(state.pendingReturns)
        flock = Flock(
            state,
            HenNavigation(map.width, map.height) { cell -> entryCost(cell, canOpenDoors = false) },
            ::forageCapacity,
            buildings::activeLayout,
            economy,
            catalog.hens,
        )
    }

    private fun allocateStackId(): Long = reserveIds(1)

    fun snapshot(): ColonySnapshot {
        val resources = economy.view()
        return ColonySnapshot(
            resources.trees,
            resources.bushes,
            resources.piles,
            resources.stockpiles,
            immutableList(buildings.all),
            immutableList(people.values),
            resources.foodPlots,
            professions.slots,
            resources.rocks,
            buildings.doorStates,
            buildings.dismantlingProgress,
            pendingReturns,
            navigation.snapshot(),
            social.relationships(),
            social.lastConversation,
            social.chronicle(),
            flock.snapshots(),
            flock.consumedForage(),
            trade.pact,
            trade.politics,
            resources.stockPriorities,
            trade.relations,
            population.snapshot(),
            army.snapshot(),
        )
    }

    data class TradeOffer(
        val partner: TradePartner,
        val freeRations: Int,
        val pact: TradePact?,
        val blocker: TradeVoteBlocker?,
        val restriction: TradeRestriction?,
        val neighborInventory: NeighborInventory,
        val embargo: TradeEmbargo?,
        val risksEmbargo: Boolean,
        val conflict: TradeConflict,
        val embargoRelief: Boolean,
        val canNegotiate: Boolean,
        val canSuspendJunco: Boolean,
        val postDisabled: Boolean,
        val terms: TradeTerms,
        val largeCargoUnlocked: Boolean,
        val postCondition: Int?,
        val garrisonAssigned: Boolean = false,
        val defendersInPosition: Int = 0,
    ) {
        val canVote: Boolean get() = blocker == null
    }

    fun tradeOffer(
        postId: Long,
        partner: TradePartner = TradePartner.VALLE_DEL_SAUCE,
        load: TradeLoad = TradeLoad.STANDARD,
    ): TradeOffer = trade.offer(postId, partner, people.values.filter { population.adult(it.id) }, currentTick, load).copy(
        garrisonAssigned = army.assignedTo(postId),
        defendersInPosition = army.inPosition(postId),
    )

    internal fun voteOnTrade(postId: Long, reserve: Int, partner: TradePartner, tick: Long, load: TradeLoad): TradePolitics.Vote? =
        trade.vote(postId, reserve, partner, tick, people.values.filter { population.adult(it.id) }, seed, load)

    fun assignTradeRoute(postId: Long, partner: TradePartner): Boolean = trade.assignRoute(postId, partner)

    fun cancelTrade(postId: Long): Boolean {
        val cancelled = trade.cancel(postId) { cancelJobs(trade::isTradeTransfer) } ?: return false
        cancelled.pendingReturn?.let(::returnTradeCargo)
        return true
    }

    fun negotiateTrade(postId: Long): Boolean = trade.negotiate(postId, currentTick)

    fun suspendJuncoTrade(postId: Long): Boolean {
        if (!trade.suspendJunco(postId, currentTick)) return false
        trade.pact?.takeIf { it.partner == TradePartner.PASO_DEL_JUNCO }?.let { cancelTrade(it.postId) }
        return true
    }

    private fun returnTradeCargo(pending: PendingReturn) {
        if (!tryReturn(pending)) pendingReturns.add(pending)
    }

    private fun updateJob(previous: Colonist, proposed: Colonist): Colonist {
        var next = proposed
        if (previous.job.reason == JobReason.BURIAL && next.job.reason != JobReason.BURIAL) burials.release(previous.id)
        if (next.pausedJob.reason == JobReason.BURIAL) next = next.clearPausedJob()
        if (previous.position != next.position && next.job.reason == JobReason.BURIAL) burials.moved(next.id, next.position)
        if (previous.job != next.job) {
            val job = next.job
            val claim = job.reservation()
            val pickup = claim?.pickup
            if (pickup != null) {
                val pile = economy.view().piles[pickup]
                next = if (pile != null && (job.sourceStackId == 0L || job.sourceStackId == pile.id) &&
                    economy.availableUnits(pickup, job.resource, next.id) >= job.units
                ) {
                    next.withJobs(job.withSourceStack(pile.id), next.pausedJob)
                } else next.assign(Job.IDLE)
            }
            if (next.job.transfers() && !hasDeliverySpace(next, next.job, buildings[next.job.buildingId])) {
                next = next.assign(Job.IDLE)
            }
            reservations.replace(next.id, next.job.reservation())
        }
        if (previous.job != next.job) navigation.navigator(previous.id).clear()
        var mind = next.mind
        if (
            mind.duty.postponed.action != Action.IDLE &&
                (!mind.duty.matches(next.job) && !mind.duty.matches(next.pausedJob))
        ) {
            mind = mind.abandonWork()
        }
        if (
            previous.job.action == Action.REST &&
                next.job.action != Action.REST &&
                mind.duty.resting
        ) {
            mind = mind.leaveRest(false)
        }
        if (
            hasEmergencyHarvest(previous) &&
                !hasEmergencyHarvest(next) &&
                mind.ration === previous.mind.ration
        ) {
            mind = mind.note(Decision.RATION, "Se canceló la recolección de emergencia.")
        }
        if (hasChosenWork(previous) && !hasChosenWork(next) && mind.work === previous.mind.work) {
            mind = mind.note(Decision.WORK, "Dejó el trabajo sin terminar.")
        }
        if (
            mind.dynamics.substitutionTarget != null &&
                !mind.isSubstitute(next.job) &&
                !mind.isSubstitute(next.pausedJob)
        ) {
            mind = mind.abandonSubstitution()
        }
        return next.withMind(mind)
    }

    fun assign(id: Long, role: Role): Boolean {
        val person = people.get(id)
        if (role.hasWorkplace || professions.usesQuotas || person == null || person.role == role || !canWork(id)) return false
        people.put(id, updateJob(person, person.changeRole(role)))
        return true
    }

    fun setProfessionSlots(role: Role, slots: Int): Boolean =
        !role.hasWorkplace && professions.setSlots(role, slots, ::distanceToWork)

    fun setWorkplaceSlots(buildingId: Long, slots: Int): Boolean {
        require(slots >= 0) { "Cupo de puestos inválido" }
        val site = buildings[buildingId] ?: return false
        if (site.workplaceRole == null || !site.complete || buildings.isDismantling(site) || slots == site.workplaceSlots) return false
        buildings.update(site.copy(workplaceSlots = slots))
        if (slots < site.workplaceSlots) releaseWorkplaceStaff(site, slots)
        if (slots == 0 && site.type == BuildingType.SCHOOL) {
            cancelJobs { job -> job.buildingId == buildingId && job.reason == JobReason.STUDYING }
        }
        recruitWorkplaceStaff()
        return true
    }

    private fun isRepairWorkshop(site: Building): Boolean =
        site.type == BuildingType.REPAIR_WORKSHOP && site.complete

    private fun releaseWorkplaceStaff(site: Building, slots: Int) {
        val role = checkNotNull(site.workplaceRole)
        people.values.filter { it.workplaceId == site.id }
            .sortedByDescending { professions.professionFit(it, role) }.drop(slots)
            .forEach { applyJob(it, it.changeRole(Role.FREE)) }
    }

    private data class WorkplaceApplication(val person: Colonist, val site: Building, val fit: Long, val distance: Int)

    private fun recruitWorkplaceStaff() {
        val staffedSites = buildings.all.filter { it.workplaceSlots > 0 && !buildings.isDismantling(it) }
        if (staffedSites.isEmpty()) return
        val occupied = people.values.filter { it.workplaceId != 0L }.groupingBy(Colonist::workplaceId).eachCount()
        val vacancies = staffedSites.associateWith { it.workplaceSlots - occupied.getOrDefault(it.id, 0) }
            .filterValues { it > 0 }.toMutableMap()
        if (vacancies.isEmpty()) return

        val applicants = mutableListOf<WorkplaceApplication>()
        for (person in people.values) {
            if (person.role != Role.FREE || !canWork(person.id)) continue
            val interests = person.professionInterests(seed)
            for (site in vacancies.keys) {
                val role = checkNotNull(site.workplaceRole)
                if (interests.getValue(role) == ProfessionInterest.DISLIKES) continue
                val layout = buildings.layout(site.id)
                val workplace = if (role == Role.TEACH) layout.inside.first() else layout.approach
                val distance = navigation.routesFrom(person.position).distance(workplace)
                if (distance >= 0) applicants.add(WorkplaceApplication(person, site, professions.professionFit(person, role), distance))
            }
        }
        applicants.sortWith(compareByDescending(WorkplaceApplication::fit).thenBy(WorkplaceApplication::distance))
        for ((person, site) in applicants) {
            val remaining = vacancies.getValue(site)
            if (remaining == 0 || people.getValue(person.id).role != Role.FREE) continue
            people[person.id] = person.takeWorkplace(site)
            vacancies[site] = remaining - 1
        }
    }

    private fun distanceToWork(person: Colonist, profession: Role): Int {
        val access = navigation.routesFrom(person.position)
        val work = availableWork(person, profession, access)
        return if (work == null) Int.MAX_VALUE else access.distance(work.nextGoal())
    }

    private fun canWork(id: Long): Boolean = population.adult(id) && !army.enlisted(id)

    fun immigration(): Population.Immigration = population.immigration()

    fun acceptImmigrants(): Boolean {
        if (!population.acceptImmigrants(currentTick)) return false
        professions.fillProfessionVacancies(::distanceToWork)
        return true
    }

    fun canFormHousehold(first: Long, second: Long): Boolean = population.canFormHousehold(first, second)

    fun formHousehold(first: Long, second: Long): Boolean = population.formHousehold(first, second, currentTick)

    fun garrisonSize(): Int = army.assignedPost()?.let(army::inPosition) ?: 0

    fun armyDuties(): Map<Long, Army.Duty> = army.duties(trade.relations.conflict.raid)

    fun designateTrainingYard(cell: Cell): Boolean = army.designateYard(cell)

    fun assignDefensePost(id: Long): Boolean = army.defend(id)

    fun enlist(id: Long): Boolean {
        val person = people[id] ?: return false
        if (!population.adult(id) || !army.enlist(id)) return false
        val roleReleased = person.changeRole(Role.FREE)
        val next = if (person.cargo > 0) {
            returnResidentCargo(person)
            roleReleased.carry(null, 0, roleReleased.job)
        } else roleReleased
        applyJob(person, next)
        professions.fillProfessionVacancies(::distanceToWork)
        return true
    }

    fun discharge(id: Long): Boolean {
        if (!army.discharge(id)) return false
        val person = people.getValue(id)
        val next = person.changeRole(Role.FREE)
        val mind = next.mind.withTrace(Decision.ARMY, null)
        applyJob(person, next.withMind(mind))
        professions.fillProfessionVacancies(::distanceToWork)
        return true
    }

    private fun returnResidentCargo(person: Colonist) {
        val pending = PendingReturn(
            person.position, checkNotNull(person.cargoType), person.cargo, person.importedWood, person.cargoId,
        )
        returnTradeCargo(pending)
    }

    private fun applyJob(previous: Colonist, proposed: Colonist) {
        people[previous.id] = updateJob(previous, proposed)
    }

    private fun addResident(person: Colonist) {
        people[person.id] = person
        navigation.restore(person.id, null)
    }

    private fun recordMilestone(tick: Long, kind: Milestone.Kind, id: Long) {
        social.recordChronicle(Milestone(tick, kind, id))
    }

    private fun familyDecision(personId: Long, partnerId: Long, motive: String, outcome: String, tick: Long) {
        if (tick == 0L) return
        val person = people.getValue(personId)
        val partner = people.getValue(partnerId)
        if (person.mind.family?.outcome == outcome) return
        val trace = MindState.Trace(
            tick, motive, "Proyecto compartido con ${partner.name}", "Deseo de cuidar a su familia",
            "Confianza mutua ${social.trust(personId, partnerId)} y ${social.trust(partnerId, personId)}", outcome,
        )
        people[personId] = person.withMind(person.mind.withTrace(Decision.FAMILY, trace))
    }

    private fun borderCells(): Sequence<Cell> = sequence {
        for (x in 0 until map.width) {
            yield(Cell(x, 0))
            if (map.height > 1) yield(Cell(x, map.height - 1))
        }
        for (y in 1 until map.height - 1) {
            yield(Cell(0, y))
            if (map.width > 1) yield(Cell(map.width - 1, y))
        }
    }

    private fun restPlaces(): List<ColonyPopulation.RestPlace> = buildList {
        for (site in buildings.all) {
            if (!site.complete || buildings.isDismantling(site)) continue
            val layout = buildings.layout(site.id)
            when (site.type) {
                BuildingType.CABIN, BuildingType.FAMILY_HOME -> {
                    val privateHome = site.id.takeIf { site.type == BuildingType.FAMILY_HOME }
                    val cells = if (privateHome == null) layout.inside else layout.inside.take(Population.FAMILY_PLACES)
                    cells.filter { navigation.passable(it) && !buildings.dismantlingAt(it) }.forEach {
                        add(ColonyPopulation.RestPlace(it, listOf(it), 0, privateHome))
                    }
                }
                BuildingType.BED -> {
                    val foot = layout.footprint.first()
                    if (roomSize(foot) > 0 && terrainWalkable(map.terrainAt(foot.x, foot.y))) {
                        add(ColonyPopulation.RestPlace(foot, layout.bedEntrances(), site.ownerId))
                    }
                }
                else -> Unit
            }
        }
    }

    fun markTree(cell: Cell, marked: Boolean): Boolean {
        if (!economy.markTree(cell, marked)) return false
        if (!marked)
            cancelJobs({ job: Job ->
                job.action == Action.CHOP && job.buildingId == 0L && cell == job.source
            })
        return true
    }

    fun markBush(cell: Cell, marked: Boolean): Boolean {
        if (!economy.markBush(cell, marked)) return false
        if (!marked)
            cancelJobs({ job: Job ->
                job.action == Action.HARVEST &&
                    !job.reason.isEmergencyHarvest() &&
                    job.buildingId == 0L &&
                    cell == job.destination
            })
        return true
    }

    fun markRock(cell: Cell, marked: Boolean): Boolean {
        if (!economy.markRock(cell, marked)) return false
        if (!marked)
            cancelJobs({ job: Job ->
                job.action == Action.QUARRY && job.buildingId == 0L && cell == job.source
            })
        return true
    }

    fun rockBlockage(cell: Cell): String {
        if (!economy.hasRock(cell)) return ""
        if (
            economy.storageSpace(
                cell,
                Resource.STONE,
                0,
            ) < catalog.deposits.getValue(ContentCatalog.Deposit.ROCK).yield
        )
            return "Falta espacio para dejar la piedra"
        if (!anyoneCanReach(cell.neighbors())) return "No hay acceso a la roca"
        return ""
    }

    fun plant(cell: Cell, kind: FoodPlot.Kind): Boolean {
        if (
            !economy.plant(
                cell,
                kind,
                { c: Cell ->
                    fertile(c) && walkable(c) && buildingAt(c) == null && floorAt(c) == null
                },
            )
        )
            return false
        if (map.clearWear(cell)) trailMarksChanged()
        cancelJobs({ job: Job -> Economy.isStorageTransferTo(job, cell) })
        return true
    }

    fun removePlanting(cell: Cell): Boolean {
        if (!economy.removePlanting(cell)) return false
        cancelJobs({ job: Job -> job.action == Action.HARVEST && cell == job.destination })
        return true
    }

    private fun fertile(cell: Cell): Boolean {
        if (!map.contains(cell.x, cell.y)) return false
        return map.terrainAt(cell.x, cell.y).canWear()
    }

    fun forageAt(cell: Cell): Int = flock.forageAt(cell)

    private fun forageCapacity(cell: Cell): Int {
        if (!contains(cell) || buildingAt(cell) != null || floorAt(cell) != null ||
            economy.hasTree(cell) || economy.hasRock(cell) || economy.hasBush(cell) ||
            economy.hasPlot(cell) || economy.hasStockpile(cell) || economy.hasPile(cell)
        ) return 0
        return when (map.terrainAt(cell.x, cell.y)) {
            Terrain.GRASS -> 3
            Terrain.SOIL -> 1
            else -> 0
        }
    }

    fun addStockpile(cell: Cell, filter: Stockpile = Stockpile.WOOD, priority: StockPriority = StockPriority.NORMAL): Boolean {
        if (
            !economy.addStockpile(
                cell,
                filter,
                priority,
                { c: Cell -> walkable(c) && buildingAt(c) == null },
            )
        )
            return false
        cancelJobs({ job: Job ->
            Economy.isStorageTransferTo(
                job,
                cell,
            ) && !filter.accepts(job.resource)
        })
        return true
    }

    fun removeStockpile(cell: Cell): Boolean {
        if (!economy.removeStockpile(cell)) return false
        cancelJobs({ job: Job -> Economy.isStorageTransferTo(job, cell) })
        return true
    }

    private fun cancelJobs(matches: (Job) -> Boolean) {
        people.replaceAll { id: Long, person: Colonist ->
            if (matches(person.job)) return@replaceAll updateJob(person, person.assign(Job.IDLE))
            if (matches(person.pausedJob))
                return@replaceAll updateJob(person, person.clearPausedJob())
            person
        }
    }

    fun buildingAt(cell: Cell?): Building? = buildings.buildingAt(cell)

    fun floorAt(cell: Cell?): Building? = buildings.floorAt(cell)

    data class Placement(val problem: Cell?, val reason: String) {
        fun valid(): Boolean {
            return problem == null
        }
    }

    fun preview(type: BuildingType, origin: Cell, rotation: Int): Placement =
        construction.preview(type, origin, rotation)

    fun previewRoom(room: RoomPlan, door: Cell?): Placement = construction.previewRoom(room, door)

    fun previewTrace(
        type: BuildingType,
        from: Cell,
        to: Cell,
        shape: TraceShape = TraceShape.defaultFor(type),
    ): Trace = construction.previewTrace(type, from, to, shape)

    @ConsistentCopyVisibility
    data class Trace
    private constructor(val cells: List<Cell>, val cost: Int, val placement: Placement) {
        companion object {
            operator fun invoke(cells: List<Cell>, cost: Int, placement: Placement): Trace =
                Trace(immutableList(cells), cost, placement)
        }
    }

    enum class TraceShape {
        LINE,
        AREA,
        FILL;

        companion object {
            fun defaultFor(type: BuildingType): TraceShape {
                return if (type.isFloor) AREA else LINE
            }
        }
    }

    fun place(type: BuildingType, origin: Cell, rotation: Int): Long {
        val check = preview(type, origin, rotation)
        require(check.valid()) { check.reason }
        val id = reserveIds(1)
        addPlan(id, type, origin, rotation)
        reprioritizeDeliveries(type, buildings.layout(id).footprint)
        return id
    }

    fun placeRoom(room: RoomPlan, door: Cell): Long {
        requireNotNull(door) { "Elegí dónde va la puerta" }
        val check = previewRoom(room, door)
        require(check.valid()) { check.reason }
        val perimeter = room.perimeter()
        var id = reserveIds(perimeter.size)
        for (cell in perimeter) {
            if (cell != door) addPlan(id++, BuildingType.WALL, cell, 0)
        }
        addPlan(id, BuildingType.DOOR, door, room.doorRotation(door))
        reprioritizeDeliveries(BuildingType.WALL, perimeter)
        return id
    }

    fun placeTrace(
        type: BuildingType,
        from: Cell,
        to: Cell,
        shape: TraceShape = TraceShape.defaultFor(type),
    ): MutableList<Long> {
        val trace = previewTrace(type, from, to, shape)
        require(trace.placement.valid()) { trace.placement.reason }
        if (trace.cells.isEmpty()) return mutableListOf<Long>()
        var id = reserveIds(trace.cells.size)
        val ids: MutableList<Long> = ArrayList<Long>(trace.cells.size)
        for (cell in trace.cells) {
            addPlan(id, type, cell, 0)
            ids.add(id++)
        }
        reprioritizeDeliveries(type, trace.cells)
        return immutableList(ids)
    }

    private fun addPlan(id: Long, type: BuildingType, origin: Cell, rotation: Int) {
        val site = Building(id, type, origin, rotation, false, 0, 0, ColonySnapshot.FULL_CONDITION, definition = catalog.buildings.getValue(type))
        buildings.add(site)
    }

    private fun reprioritizeDeliveries(type: BuildingType, footprint: List<Cell>) {
        // Cargo stays with its carrier when a new construction takes priority over storage.
        cancelJobs({ job: Job ->
            job.transfers() &&
                job.buildingId == 0L &&
                (job.resource == catalog.buildings.getValue(type).material ||
                    (!type.isFloor && footprint.contains(job.destination)))
        })
    }

    fun cancel(id: Long): Boolean {
        val site = buildings[id]
        if (site == null || site.complete) return false
        val layout: BuildingType.Layout = buildings.layout(id)
        removeBuilding(site)
        cancelJobs({ job: Job -> job.buildingId == id })
        if (site.delivered > 0) {
            val anchor = if (layout.door == null) site.origin else layout.door
            val pending = PendingReturn(anchor, site.material(), site.delivered, site.importedWood, site.materialId)
            if (!tryReturn(pending)) pendingReturns.add(pending)
        }
        return true
    }

    private fun removeBuilding(site: Building) {
        val id = site.id
        val layout = buildings.remove(site)
        trade.postRemoved(site)
        army.postRemoved(id)
        population.releaseHome(id)
        if (site.complete) {
            if (site.type == BuildingType.COOP) {
                economy.removeCoop(layout.inside.first())
                flock.loseHome(id)
            }
            if (site.type.isFloor) minimumEntryCost = minimumColonistEntryCost()
            navigationChanged()
        }
    }

    private fun tryReturn(pending: PendingReturn): Boolean {
        val anchor = pending.anchor
        val starts: MutableList<Cell> = ArrayList<Cell>()
        starts.add(anchor)
        starts.addAll(anchor.neighbors())
        val products = mapOf(pending.material to pending.units)
        val attempted: MutableList<Routes> = ArrayList<Routes>()
        for (start in starts) {
            if (
                !routePassable(start) ||
                    !anyoneCanReach(listOf(start)) ||
                    attempted.any { route: Routes -> route.distance(start) >= 0 }
            )
                continue
            if (
                start == anchor &&
                    buildingAt(anchor) == null &&
                    !construction.hasActiveWork(floorAt(anchor)) &&
                    economy.isReturnGround(
                        anchor,
                        pending.material,
                    ) &&
                    economy.deliver(anchor, pending.material, pending.units, 0, pending.importedWood, pending.id)
            )
                return true
            val drops = planReturns(start, mutableListOf<Cell>(), products, pending.importedWood)
            if (drops != null) {
                economy.depositReturns(drops, pending.material, pending.id)
                return true
            }
            attempted.add(navigation.routesFrom(start))
        }
        return false
    }

    private fun planReturns(
        start: Cell,
        excluded: List<Cell>,
        products: Map<Resource, Int>,
        importedWood: Int,
    ): Map<Cell, ItemStack>? {
        if (products.isEmpty()) return emptyMap()
        val access = navigation.routesFrom(start)
        val candidates: MutableList<Cell> = ArrayList<Cell>()
        for (y in 0..<map.height) {
            for (x in 0..<map.width) {
                val cell = Cell(x, y)
                val floor = floorAt(cell)
                if (
                    access.distance(cell) >= 0 &&
                        !excluded.contains(cell) &&
                        buildingAt(cell) == null &&
                        !construction.hasActiveWork(floor)
                )
                    candidates.add(cell)
            }
        }
        candidates.sortBy(access::distance)
        return economy.planReturns(candidates, products, importedWood)
    }

    fun designateDismantling(id: Long): Boolean {
        val site = buildings[id]
        if (site == null || !site.complete || buildings.isDismantling(site) || construction.hasOtherLayerWork(site))
            return false
        val pact = trade.pact
        if (pact?.postId == id && !pact.received) {
            if (trade.relations.conflict.raid?.postId != id && site.condition > 0) return false
            if (pact.arrivalTick == null) cancelTrade(id)
        }
        if (site.type == BuildingType.CEMETERY) {
            if (burials.occupied(id)) return false
            burials.close(id)
        }
        buildings.setDismantlingProgress(id, 0)
        if (site.workplaceRole != null) releaseWorkplaceStaff(site, 0)
        if (site.type == BuildingType.FAMILY_HOME) population.releaseHome(id)
        val layout: BuildingType.Layout = buildings.layout(id)
        val nest: Cell? = if (site.type == BuildingType.COOP) layout.inside.first() else null
        cancelJobs({ job: Job ->
            job.buildingId == id ||
                (job.action == Action.HARVEST && job.destination == nest) ||
                (site.type == BuildingType.DEPOT &&
                    job.transfers() &&
                    job.buildingId == 0L &&
                    layout.inside.contains(job.destination)) ||
                (site.type == BuildingType.DEPOT && pact != null && job.action == Action.PICK_UP &&
                    trade.isTradeTransfer(job) && job.source in layout.inside)
        })
        return true
    }

    fun cancelDismantling(id: Long): Boolean {
        if (!buildings.cancelDismantling(id)) return false
        cancelJobs({ job: Job -> job.action == Action.DISMANTLE && job.buildingId == id })
        if (buildings.requireSite(id).workplaceRole != null) recruitWorkplaceStaff()
        return true
    }

    fun setDoorOpen(id: Long, open: Boolean): Boolean {
        val current = buildings.doorState(id)
        if (current == null) return false
        val door = checkNotNull(buildings.layout(id).door)
        val next =
            if (open) DoorState.HELD_OPEN
            else if (doorOccupied(door)) DoorState.CLOSING else DoorState.CLOSED
        if (next == current) return false
        buildings.setDoorState(id, next)
        if (next.open() != current.open()) doorPassageChanged(door, next.open(), null)
        return true
    }

    private fun occupied(cell: Cell?): Boolean {
        return people.values.any { person: Colonist -> person.position == cell }
    }

    private fun doorOccupied(cell: Cell?): Boolean =
        occupied(cell) || flock.anyAt { it == cell } || (cell != null && trade.soldierAt(cell))

    private fun move(person: Colonist, navigator: Navigator): Colonist {
        var walking = person
        var budget = COLONIST_POINTS_PER_TICK
        while (budget > 0) {
            val next = navigator.nextStep() ?: break
            val doorway = buildings.doorwayAt(next)
            if (doorway != null && buildings.doorState(doorway.id) == DoorState.CLOSED) {
                // Opening a door takes a full tick.
                if (budget == COLONIST_POINTS_PER_TICK) {
                    buildings.recordDoorUse(next)
                    buildings.setDoorState(doorway.id, DoorState.AUTO_OPEN)
                    doorPassageChanged(next, true, navigator)
                }
                break
            }
            if (doorway != null) buildings.recordDoorUse(next)
            val terrain = map.terrainAt(next.x, next.y)
            val step = navigator.walk(walkingCost(next, catalog.terrain.getValue(terrain)), budget)
            val arrived = step.arrived ?: break
            recordFootstep(arrived, terrain)
            walking = walking.move(arrived)
            budget = step.remainingBudget
        }
        return walking
    }

    private fun recordFootstep(cell: Cell, terrain: Terrain) {
        val floor = floorAt(cell)
        if (floor != null && floor.complete && floor.condition > 0) {
            val wear = when (floor.type) {
                BuildingType.DIRT_FLOOR -> 3
                BuildingType.WOOD_FLOOR -> 2
                else -> 1
            }
            buildings.update(floor.wear(wear))
        }
        if (terrain.canWear() && !economy.hasPlot(cell) && !economy.hasBush(cell) &&
            buildingAt(cell)?.complete != true && floor?.complete != true
        ) {
            map.recordFootstep(cell)
        }
    }

    fun siteNeedsClearing(id: Long): Boolean {
        val site = buildings[id]
        if (site == null || site.complete) return false
        val layout: BuildingType.Layout = buildings.layout(id)
        if (
            layout.approach != null &&
                (economy.hasTree(layout.approach) || economy.hasRock(layout.approach))
        )
            return true
        for (cell in layout.footprint) {
            if (
                economy.hasTree(cell) ||
                    economy.hasRock(cell) ||
                    economy.hasBush(cell) ||
                    (!site.type.isFloor && (economy.hasPlot(cell) || economy.hasPile(cell)))
            )
                return true
        }
        return false
    }

    fun siteBlockage(id: Long): String {
        val site = buildings[id]
        if (site == null) return ""
        val layout: BuildingType.Layout = buildings.layout(id)
        if (buildings.isDismantling(site)) {
            val stands = dismantlingStands(layout)
            if (!anyoneCanReach(stands)) return "No hay acceso para desmontar"
            if (buildings.dismantlingProgress[id]!! < site.definition.dismantleWork) return ""
            if (layout.footprint.any { cell: Cell -> this.occupied(cell) })
                return "Espera que los ocupantes salgan"
            if (!hasSalvageSpace(site, stands))
                return "Falta espacio accesible para dejar los materiales"
            return ""
        }
        if (site.complete && !site.needsRepair()) return ""
        if (!anyoneCanReach(layout.workStands)) return "No hay acceso a la obra"
        if (siteNeedsClearing(id)) {
            val cells: MutableList<Cell> = ArrayList<Cell>(layout.footprint)
            if (layout.approach != null) cells.add(layout.approach)
            for (cell in cells) {
                if (!economy.hasRock(cell)) continue
                val blockage = rockBlockage(cell)
                if (!blockage.isEmpty()) return blockage
            }
            if (cells.any { cell: Cell -> economy.hasRock(cell) })
                return "Hay que extraer la piedra"
            if (cells.any { cell: Cell -> economy.hasTree(cell) })
                return "Hay que talar los árboles de la obra"
            if (cells.any { cell: Cell -> economy.hasPile(cell) })
                return "Hay que retirar las pilas de la obra"
            return "Hay que despejar la vegetación de la obra"
        }
        if (
            !site.complete &&
                site.progress + 1 == site.workNeeded() &&
                (people.values.any { person: Colonist -> mustVacate(layout, person.position) } ||
                    flock.anyAt(henClosingCells(site)::contains))
        )
            return "Espera que los ocupantes salgan"
        if (construction.hasOtherLayerWork(site)) return "Hay otra obra activa en la misma casilla"
        if (site.needsRepair() && (site.type.isFloor || buildings.all.any(::isRepairWorkshop)) &&
            people.values.none { it.role == Role.REPAIR }) return "Espera un reparador"
        if (site.delivered < site.cost()) {
            val reserved =
                (site.cost() -
                    site.delivered -
                    people.values
                        .filter { person: Colonist -> person.job.buildingId == site.id }
                        .sumOf { person: Colonist -> person.job.units })
            return if (reserved > 0) "Falta " + site.material().label
            else "Espera la entrega de " + site.material().label
        }
        return ""
    }

    fun walkable(cell: Cell?): Boolean {
        return entryCost(cell, canOpenDoors = false) >= 0
    }

    private fun routePassable(cell: Cell?): Boolean {
        return entryCost(cell, canOpenDoors = true) >= 0
    }

    private fun contains(cell: Cell): Boolean = map.contains(cell.x, cell.y)

    private fun terrainWalkable(terrain: Terrain): Boolean = catalog.terrain.getValue(terrain) > 0

    private fun colonistEntryCost(cell: Cell): Int = entryCost(cell, canOpenDoors = true, forColonist = true)

    private fun walkingCost(cell: Cell, terrainTicks: Int = catalog.terrain.getValue(map.terrainAt(cell.x, cell.y))): Int =
        if (terrainTicks < 0) -1
        else floorAt(cell)?.takeIf(Building::complete)?.type?.floorEntryCost ?: terrainTicks * COLONIST_POINTS_PER_TICK

    private fun minimumColonistEntryCost(): Int =
        buildings.all.asSequence().filter(Building::complete).mapNotNull { it.type.floorEntryCost }
            .minOrNull() ?: COLONIST_POINTS_PER_TICK

    private fun entryCost(cell: Cell?, canOpenDoors: Boolean, forColonist: Boolean = false): Int {
        if (
            cell == null || !contains(cell) ||
                buildings.blocks(cell) ||
                economy.hasTree(cell) ||
                economy.hasRock(cell)
        )
            return -1
        val terrainTicks = catalog.terrain.getValue(map.terrainAt(cell.x, cell.y))
        if (terrainTicks < 0) return -1
        val cost = if (forColonist) walkingCost(cell, terrainTicks) else terrainTicks
        val doorCost = if (forColonist) COLONIST_POINTS_PER_TICK else 1
        val doorway = buildings.doorwayAt(cell)
        if (doorway == null || buildings.doorState(doorway.id)!!.open()) return cost
        return if (canOpenDoors) cost + doorCost else -1
    }

    fun navigationChanged() {
        navigation.accessChanged()
        flock.accessChanged()
        trade.accessChanged()
    }

    internal fun trailMarksChanged() {
        navigation.trailMarksChanged()
    }

    private fun doorPassageChanged(door: Cell, opened: Boolean, opener: Navigator?) {
        navigation.doorChanged(door, opened, opener)
        flock.accessChanged()
        trade.accessChanged()
    }

    private fun anyoneCanReach(cells: List<Cell>): Boolean {
        return people.values.any { person: Colonist ->
            cells.any { cell: Cell -> navigation.routesFrom(person.position).distance(cell) >= 0 }
        }
    }

    fun roomSize(cell: Cell?): Int = buildings.roomSize(cell)

    fun assignBedOwner(bedId: Long, ownerId: Long): Boolean {
        val bed = buildings[bedId]
        if (
            bed == null ||
                bed.type != BuildingType.BED ||
                !bed.complete ||
                buildings.isDismantling(bed) ||
                bed.ownerId == ownerId
        )
            return false
        require(!(ownerId != 0L && !people.containsKey(ownerId))) { "Colono desconocido" }
        buildings.update(bed.withOwner(ownerId))
        if (ownerId != 0L) {
            people.replaceAll { id: Long, person: Colonist ->
                (if (
                    person.job.action == Action.REST &&
                        person.job.buildingId == bedId &&
                        id != ownerId
                )
                    updateJob(
                        person,
                        resumePausedJob(person),
                    )
                else person)
            }
        }
        return true
    }

    fun finishDay(day: Day) {
        for (site in buildings.all) {
            if (site.complete && site.condition > 0 && !buildings.isDismantling(site)) {
                buildings.update(site.wear(ColonySnapshot.DAILY_BUILDING_WEAR))
            }
        }
        flock.finishDay(day)
        trade.finishDay()
        economy.finishDay(
            day,
            { cell: Cell -> this.fertile(cell) },
            { cell: Cell ->
                cancelJobs({ job: Job -> job.action == Action.HARVEST && cell == job.destination })
            },
        )
    }

    fun tick(tick: Long) {
        currentTick = tick
        if (population.advanceDate(tick, ::endInfantCare, ::finishEducation, ::die)) professions.fillProfessionVacancies(::distanceToWork)
        buildings.clearDoorUse()
        henDangers.clear()
        pendingReturns.removeIf { pending: PendingReturn -> this.tryReturn(pending) }
        wearOccupiedBuildings()
        people.replaceAll { id: Long, person: Colonist ->
            val updated = person.updateNeeds(tick, seed)
            if (population.infant(id)) updated else observeFood(updated, tick)
        }
        for (person in people.values) if (!population.infant(person.id) || people.size == 1) seekFood(person, tick)
        people.replaceAll { id: Long, person: Colonist ->
            updateJob(person, stepAside(if (population.infant(id)) person else seekRest(person, tick)))
        }
        seekInfantCare(tick)
        army.plan(tick, trade.relations.conflict.raid, ::applyJob)
        recruitWorkplaceStaff()
        schools.plan(tick, ::applyJob)
        burials.plan()
        for (role in Role.PROFESSIONS) claimWork(role, tick)
        claimWork(Role.FREE, tick)
        for (person in people.values) if (!population.infant(person.id) || people.size == 1) seekForage(person)
        people.replaceAll { id: Long, person: Colonist -> updateJob(person, execute(person, tick)) }
        if (!flock.isEmpty()) {
            val closingFootprints = buildings.all
                .filter { !it.complete && it.progress + 1 == it.workNeeded() && it.suppliedWork() == it.workNeeded() }
                .map(::henClosingCells)
                .filter { it.isNotEmpty() }
            flock.tick(tick, WorldCalendar.at(tick, seed).isDaylight, henDangers, closingFootprints) { cell ->
                buildings.recordDoorUse(cell)
            }
        }
        buildings.closeUnusedDoors(::doorOccupied) { door ->
            doorPassageChanged(door, false, null)
        }
        val battlePost = trade.relations.conflict.raid?.postId
        trade.advance(tick, ::allocateStackId, ::returnTradeCargo) { raid, strikeInterval ->
            army.intercept(raid, tick, strikeInterval, ::applyJob)
        }
        if (trade.relations.conflict.history.takeLast(2).any {
                it.tick == tick && it.kind == TradeConflict.Event.Kind.MILITARY_VICTORY
            }) {
            battlePost?.let { recordMilestone(tick, Milestone.Kind.MILITARY_VICTORY, it) }
        }
        social.converse(tick, people) { !population.infant(it) }
    }

    private fun henClosingCells(site: Building): List<Cell> {
        val layout = buildings.layout(site.id)
        return if (site.type.hasRoof()) layout.footprint else layout.blocked + listOfNotNull(layout.door)
    }

    private fun withinTwoWalkableSteps(from: Cell, to: Cell): Boolean {
        val distance = from.distanceTo(to)
        if (distance > 2 || !walkable(from) || !walkable(to)) return false
        return distance < 2 || from.neighbors().any { it.distanceTo(to) == 1 && walkable(it) }
    }

    private fun observeFood(person: Colonist, tick: Long): Colonist {
        val position = person.position
        val radius: Int = MindState.PERCEPTION_RADIUS
        val visible = ArrayList<Cell>()
        for (dy in -radius..radius) {
            val rowRadius = radius - abs(dy)
            for (dx in -rowRadius..rowRadius) {
                val cell = position.plus(dx, dy)
                if (economy.hasHarvestableFood(cell)) visible.add(cell)
            }
        }
        visible.sortWith(compareBy(position::distanceTo).thenBy { it })
        val closest = visible.subList(0, min(visible.size, MindState.FOOD_MEMORY_LIMIT))
        return person.withMind(person.mind.observeFood(closest, position, tick))
    }

    private fun claimWork(role: Role, tick: Long) {
        for (person in people.values) {
            val current = person.job.action
            if (!canWork(person.id) || person.job.reason == JobReason.TEACHING || person.role != role || (current != Action.IDLE && current != Action.SHELTER))
                continue
            val next = chooseWork(person, tick)
            if (next !== person) people.put(person.id, updateJob(person, next))
        }
    }

    private fun seekForage(person: Colonist) {
        val job = person.job
        val foraging = job.reason == JobReason.FOOD_SHORTAGE
        val hungry = person.hunger >= ColonySnapshot.HUNGER_CRITICAL
        if (person.cargo > 0 || job.action.interruptsWork() || (job.action == Action.MOVE && job.reason != JobReason.BURIAL)) return
        if (!foraging && job.action == Action.HARVEST) return
        if (!foraging && !hungry && job.action != Action.IDLE && job.action != Action.SHELTER) return

        val access = navigation.routesFrom(person.position)
        if (economy.meal(person, access::distance, includeReserved = !hungry) != null) {
            if (foraging) people[person.id] = updateJob(person, person.assign(Job.IDLE))
            return
        }
        if (foraging) return

        // Count food being harvested or brought to storage within reach of this colonist.
        if (people.values.any { other ->
                val incoming = other.job
                val deliversRations = incoming.action == Action.DELIVER &&
                    incoming.buildingId == 0L && incoming.resource == Resource.FOOD
                val harvestsRations = incoming.action == Action.HARVEST &&
                    economy.hasHarvestableFood(incoming.destination)
                (deliversRations || harvestsRations) && access.distance(incoming.destination) >= 0
            }
        ) return

        val harvest = economy.harvestJob(
            person,
            access::distance,
            included = { cell -> !buildings.dismantlingAt(cell) },
            includeUnmarkedBushes = true,
        ) ?: return
        people[person.id] = updateJob(person, person.assign(harvest.withReason(JobReason.FOOD_SHORTAGE)))
    }

    private fun die(id: Long) {
        val person = people.getValue(id)
        if (person.job.action == Action.EAT) resolveSharing(person, false, currentTick)
        population.died(person, army.enlisted(id), currentTick)
        burials.release(id)
        army.discharge(id)
        trade.removeWorker(id)
        reservations.replace(id, null)
        navigation.remove(id)
        buildings.all.filter { it.ownerId == id }.forEach { buildings.update(it.withOwner(0)) }
        if (person.cargo > 0) returnResidentCargo(person)
        people.remove(id)
    }

    private fun finishEducation(id: Long, lessons: Int) {
        val person = people.getValue(id)
        val points = (lessons / ColonySchools.TICKS_PER_LEARNING_POINT).coerceAtMost(ColonySchools.MAX_LEARNING_POINTS)
        if (points > 0) {
            people[id] = Role.PROFESSIONS.fold(person) { student, profession -> student.gainExperience(profession, points) }
        }
    }

    private fun endInfantCare(childId: Long) {
        for (person in people.values) {
            val care = listOf(person.job, person.pausedJob).firstOrNull {
                it.reason == JobReason.INFANT_CARE && it.buildingId == childId
            } ?: continue
            val cleared = if (person.job == care) person.assign(Job.IDLE) else person.clearPausedJob()
            if (care.action == Action.DELIVER && cleared.cargo > 0) {
                returnResidentCargo(cleared)
                applyJob(person, cleared.carry(null, 0, cleared.job))
            } else applyJob(person, cleared)
        }
    }

    private fun seekInfantCare(tick: Long) {
        for ((parentIds, child) in population.householdsWithInfants()) {
            if (child.hunger < ColonySnapshot.HUNGER_CRITICAL) continue
            val parents = parentIds.mapNotNull(people::get)
            val adults = parents.ifEmpty { people.values.filter { population.adult(it.id) } }
            if (adults.any { person ->
                    listOf(person.job, person.pausedJob).any { it.reason == JobReason.INFANT_CARE && it.buildingId == child.id }
                }) continue
            val carers = adults.filter {
                !it.job.action.interruptsWork() && it.job.reason != JobReason.INFANT_CARE &&
                    (it.job.action != Action.MOVE || it.job.reason in listOf(JobReason.MILITARY_DEFENSE, JobReason.BURIAL)) &&
                    it.cargo == 0 && it.hunger < ColonySnapshot.HUNGER_CRITICAL && it.health > 0
            }.sortedWith(compareByDescending<Colonist> { social.trust(it.id, child.id) }
                .thenBy { army.enlisted(it.id) }.thenBy { it.position.distanceTo(child.position) })
            for (carer in carers) {
                val access = navigation.routesFrom(carer.position)
                if (access.distance(child.position) < 0) continue
                val meal = economy.meal(carer, access::distance) ?: continue
                val job = Job(Action.PICK_UP, child.id, meal, child.position, 1, Resource.FOOD, JobReason.INFANT_CARE)
                val trace = MindState.Trace(
                    tick, "El bebé necesita comer", "Recuerda dónde hay raciones", "Deseo de cuidar a su familia",
                    "Puede ir al acopio y volver al alojamiento.", "Reservó una ración para ${child.name}.",
                )
                applyJob(carer, carer.assign(job).withMind(carer.mind.withTrace(Decision.FAMILY, trace)))
                break
            }
        }
    }

    private fun feedInfant(person: Colonist, childId: Long, tick: Long): Colonist {
        val child = people.getValue(childId)
        val trace = MindState.Trace(
            tick, "Recibió alimento", "", "Alivio del hambre", "", "${person.name} le llevó una ración.",
        )
        people[childId] = child.finishMeal().withMind(child.mind.withTrace(Decision.FAMILY, trace))
        if (social.trust(childId, person.id) < 2) {
            social.recordCare(childId, person.id)
        }
        return person.carry(null, 0, Job.IDLE)
            .withMind(person.mind.note(Decision.FAMILY, "Entregó la ración a ${child.name}."))
    }

    private fun seekFood(person: Colonist, tick: Long) {
        var person = person
        if (!needsMeal(person)) return
        val access = navigation.routesFrom(person.position)
        val meal = economy.meal(person, access::distance)
        if (meal == null) {
            trade.reactToFoodShortage(person, tick, access)
            return
        }
        if (hasEmergencyHarvest(person)) {
            val next =
                if (person.job.reason == JobReason.EMERGENCY_HARVEST) person.assign(Job.IDLE)
                else person.clearPausedJob()
            person =
                updateJob(
                    person,
                    next.withMind(
                        next.mind.note(
                            Decision.RATION,
                            "Interrumpió la recolección porque encontró una ración disponible.",
                        )
                    ),
                )
            people.put(person.id, person)
        }
        var other = rationRival(person, meal, access)
        if (other == null) {
            reserveMeal(person, meal)
            return
        }

        // The existing order opens the first dispute. Give the next turn to the other colonist.
        if (lastResolvedDispute(person) > lastResolvedDispute(other)) {
            val first = person
            person = other
            other = first
        }
        val alternative = foodAlternative(person)
        val evaluation: Evaluation =
            RationDecision.evaluate(
                tick,
                seed,
                person,
                other,
                meal,
                alternative.cell,
                alternative.travelTicks,
                alternative.unavailable,
                social.trust(person.id, other.id),
            )
        val decision = evaluation.decision
        var mind = person.mind.withTrace(Decision.RATION, evaluation.trace)
        if (evaluation.repression) mind = mind.withRepressedWish(tick)
        if (decision.status == RationDecision.Status.KEPT) mind = mind.reserveOwnRation(tick)
        var next = person.withScarcity(person.scarcity.withDecision(decision)).withMind(mind)
        if (evaluation.harvest) {
            next =
                next.assign(
                    Job(Action.HARVEST, 0, null, alternative.cell, 0)
                        .withReason(JobReason.EMERGENCY_HARVEST)
                )
        }
        next = updateJob(person, next)
        people.put(person.id, next)
        reserveMeal(if (decision.status == RationDecision.Status.PENDING) other else next, meal)
    }

    private data class FoodAlternative(
        val cell: Cell?,
        val travelTicks: Int,
        val unavailable: String?,
    ) {
        internal constructor(unavailable: String?) : this(null, -1, unavailable)
    }

    private fun foodAlternative(person: Colonist): FoodAlternative {
        if (person.hunger >= RationDecision.KEEP_HUNGER)
            return FoodAlternative("Hambre demasiado alta")
        if (person.cargo > 0) return FoodAlternative("Necesita dejar la carga")
        if (person.job.action.interruptsWork() || person.job.action == Action.MOVE) {
            return FoodAlternative("No puede cambiar la tarea actual")
        }
        val access = navigation.routesFrom(person.position)
        var closest: Cell? = null
        var closestCost = Int.MAX_VALUE
        for (observation in person.mind.food) {
            val cell = observation.cell
            val distance = access.distance(cell)
            val travelTicks = Math.ceilDiv(distance, COLONIST_POINTS_PER_TICK)
            if (
                distance < 0 ||
                    travelTicks > MAX_EMERGENCY_TRAVEL ||
                    person.hunger + travelTicks >= RationDecision.KEEP_HUNGER ||
                    !canHarvestInEmergency(
                        person,
                        cell,
                    )
            )
                continue
            if (
                distance < closestCost ||
                    (distance == closestCost && (closest == null || cell < closest))
            ) {
                closest = cell
                closestCost = distance
            }
        }
        if (closest == null)
            return FoodAlternative(
                if (person.mind.food.isEmpty()) "Sin una fuente conocida"
                else
                    "Fuentes conocidas agotadas, reservadas, sin espacio o fuera de alcance (hasta 20 ticks)"
            )
        return FoodAlternative(closest, Math.ceilDiv(closestCost, COLONIST_POINTS_PER_TICK), "")
    }

    private fun canHarvestInEmergency(person: Colonist, cell: Cell): Boolean {
        return !buildings.dismantlingAt(cell) && economy.canHarvest(person, cell, false, true)
    }

    private fun rationRival(person: Colonist, meal: Cell, access: Routes): Colonist? {
        if (hasFoodPickup(person) || hasPendingShare(person)) return null
        for (other in people.tailMap(person.id, false).values) {
            if (
                !population.infant(other.id) && needsMeal(other) &&
                    !hasFoodPickup(other) &&
                    !hasPendingShare(other) &&
                    !hasEmergencyHarvest(other) &&
                    economy.isOnlyFreeRation(
                        meal,
                        access::distance,
                    ) &&
                    economy.isOnlyFreeRation(
                        meal,
                        { cell: Cell -> navigation.routesFrom(other.position).distance(cell) },
                    )
            )
                return other
        }
        return null
    }

    private fun reserveMeal(person: Colonist, meal: Cell) {
        people.put(
            person.id,
            updateJob(
                person,
                person.pauseFor(Job(Action.EAT, 0, null, meal, 1, Resource.FOOD)),
            ),
        )
    }

    private fun seekRest(person: Colonist, tick: Long): Colonist {
        var person = person
        if (person.inBed() && canRestAt(person, buildings[person.job.buildingId])) {
            if (!person.mind.duty.resting) {
                val paused = person.pausedJob
                val leftWork =
                    person.mind.duty.matches(paused) &&
                        canReserveAgain(person, paused) &&
                        reachable(paused, navigation.routesFrom(person.position))
                person = person.withMind(person.mind.beginRest(leftWork, tick))
            }
            return person.withFatigue(max(0, person.fatigue - ColonySnapshot.REST_RECOVERY))
        }
        person = person.withFatigue(min(ColonySnapshot.MAX_FATIGUE, person.fatigue + 1))
        if (
            person.fatigue < ColonySnapshot.FATIGUE_REST_THRESHOLD ||
                person.job.action.interruptsWork()
        )
            return person
        val rest = restJob(person)
        val emergency = person.job.reason.isEmergencyHarvest()
        val current = person.job
        val dutyWork =
            current.reason == JobReason.OWN_PROFESSION &&
                canReserveAgain(person, current) &&
                reachable(current, navigation.routesFrom(person.position))
        val duty = person.effectiveDuty(seed, tick)
        val threshold: Int =
            if (emergency) ColonySnapshot.MAX_FATIGUE
            else ColonySnapshot.FATIGUE_REST_THRESHOLD + (if (dutyWork) 5 * duty else 0)
        val canRest = rest != null && person.fatigue >= threshold
        var choices =
            if (emergency) "Recolección de emergencia · límite " + ColonySnapshot.MAX_FATIGUE
            else
                ("Umbral " +
                    threshold +
                    " = " +
                    ColonySnapshot.FATIGUE_REST_THRESHOLD +
                    (if (dutyWork) " + 5 × " + duty + " por la exigencia del ideal del oficio"
                    else ""))
        if (rest == null) choices += "\nDescansar · sin cama libre y accesible"
        else {
            val destination = rest.destinationCell
            choices += "\nDescansar en ${destination.x}, ${destination.y}"
        }
        val outcome =
            if (canRest) "Reservó una plaza para descansar."
            else if (rest == null) "Siguió despierto."
            else "Postergó el descanso para seguir trabajando."
        var mind =
            person.mind.withTrace(
                Decision.REST,
                MindState.Trace(
                    tick,
                    "Cansancio " + person.fatigue,
                    "",
                    ("Ello · exigencia de aliviar la tensión\nSuperyó · ideal del oficio " +
                        person.duty(seed) +
                        " + culpa inconsciente " +
                        person.mind.dutyGuilt(tick)),
                    choices,
                    outcome,
                ),
            )
        if (rest != null && dutyWork) mind = mind.postpone(current)
        person = person.withMind(mind)
        return if (canRest) person.pauseFor(rest) else person
    }

    private fun restJob(person: Colonist): Job? {
        val access = navigation.routesFrom(person.position)
        var best: Job? = null
        var nearest = Int.MAX_VALUE
        var preferred = false
        for (site in buildings.all) {
            if (!canRestAt(person, site)) continue
            val layout: BuildingType.Layout = buildings.layout(site.id)
            val owned = site.ownerId == person.id
            if (!owned && preferred) continue
            val bed =
                if (site.type == BuildingType.BED) layout.footprint.first()
                else
                    availableStand(
                        person,
                        access,
                        restCells(site, person),
                    )
            if (bed == null || economy.reservedStand(person, bed)) continue
            var distance = access.distance(bed)
            if (distance < 0 && site.type == BuildingType.BED) {
                val entrance: Cell? = restEntrance(access, layout)
                if (entrance != null)
                    distance = access.distance(entrance) + walkingCost(bed)
            }
            if (distance >= 0 && ((owned && !preferred) || distance < nearest)) {
                best = Job(Action.REST, site.id, null, bed, 0)
                nearest = distance
                preferred = owned
            }
        }
        return best
    }

    private fun canRestAt(person: Colonist, site: Building?): Boolean {
        if (site == null || !site.complete || buildings.isDismantling(site)) return false
        if (site.type == BuildingType.CABIN) return true
        if (site.type == BuildingType.FAMILY_HOME) return population.familyCanUse(person.id, site.id)
        if (site.type != BuildingType.BED || (site.ownerId != 0L && site.ownerId != person.id))
            return false
        val foot: Cell = buildings.layout(site.id).footprint.first()
        return terrainWalkable(map.terrainAt(foot.x, foot.y)) &&
            !buildings.dismantlingAt(foot) &&
            roomSize(foot) > 0
    }

    private fun stepAside(person: Colonist): Colonist {
        if (
            buildings.dismantlingAt(person.position) &&
                person.job.action != Action.MOVE &&
                person.job.action != Action.EAT
        ) {
            var site = buildingAt(person.position)
            if (site == null || !buildings.isDismantling(site)) site = floorAt(person.position)
            val layout: BuildingType.Layout = buildings.layout(site!!.id)
            // Dejá que atraviese la obra si su destino ya está fuera de la huella.
            val goal = person.job.nextGoal()
            if (goal != null && goal !in layout.footprint) return person
            val exit =
                availableStand(person, navigation.routesFrom(person.position), dismantlingStands(layout))
            if (exit != null) return person.assign(Job(Action.MOVE, 0, null, exit, 0))
        }
        if (person.job.action.interruptsWork() || person.job.action == Action.MOVE) return person
        val site = buildingAt(person.position)
        if (
            site == null ||
                site.complete ||
                site.progress + 1 < site.workNeeded() ||
                siteNeedsClearing(site.id)
        )
            return person
        val layout: BuildingType.Layout = buildings.layout(site.id)
        if (!mustVacate(layout, person.position)) return person
        val goal = person.job.nextGoal()
        if (goal != null && !mustVacate(layout, goal)) return person
        val exit = constructionExit(person, layout, navigation.routesFrom(person.position))
        return if (exit == null) person else person.assign(Job(Action.MOVE, 0, null, exit, 0))
    }

    private fun wearOccupiedBuildings() {
        for (site in buildings.all) {
            if (!site.complete || site.condition == 0 || site.type.isFloor) continue
            var uses = 0
            for (person in people.values) {
                if (buildings.layout(site.id).footprint.contains(person.position)) uses++
            }
            if (uses > 0) buildings.update(site.wear(uses))
        }
    }

    private fun chooseWork(person: Colonist, tick: Long): Colonist {
        val access = navigation.routesFrom(person.position)
        val choice = workSelection.choose(person, tick, access) { profession, reaction ->
            availableWork(person, profession, access, reaction)
        }
        if (choice != null) return choice
        val idle = idleJob(person)
        return if (idle == person.job) person else person.assign(idle)
    }

    private fun availableWork(
        person: Colonist,
        profession: Role,
        access: Routes,
        reaction: TradePolitics.Reaction.Kind? = null,
    ): Job? {
        if (profession == Role.TEACH) return null
        if (profession == Role.REPAIR && person.role != Role.REPAIR) return null
        if (person.cargo > 0 && profession != Role.HAUL && profession != Role.BUILD && profession != Role.REPAIR) return null
        var best =
            when (profession) {
                Role.GATHER ->
                    preferWork(
                        economy.harvestJob(
                            person,
                            access::distance,
                            { cell: Cell -> economy.harvestProfession(cell) == profession },
                        ),
                        economy.quarryJob(
                            person,
                            access::distance,
                            0,
                            economy.view().rocks.keys,
                        ),
                        access,
                        reaction,
                    )

                Role.FARM ->
                    economy.harvestJob(
                        person,
                        access::distance,
                        { cell: Cell -> economy.harvestProfession(cell) == profession },
                    )

                Role.LUMBER ->
                    economy.chopJob(
                        person,
                        access::distance,
                        0,
                    )

                Role.HAUL -> {
                    val shipment = if (trade.prefersOtherWork(reaction)) null else trade.transferJob(person, access)
                    shipment ?: economy.storageJob(person, access::distance)
                }

                Role.BUILD,
                Role.TEACH,
                Role.REPAIR,
                Role.FREE -> null
            }
        val legacyRepair = profession == Role.BUILD && buildings.all.none(::isRepairWorkshop)
        var siteWork: Job? = null
        var repairWork: Job? = null
        for (site in buildings.all) {
            if (buildings.isDismantling(site)) {
                if (profession == Role.BUILD && person.cargo == 0)
                    siteWork = preferWork(siteWork, dismantleJob(person, access, site), access, reaction)
                continue
            }
            if (site.complete && (!site.needsRepair() || construction.hasOtherLayerWork(site))) continue
            if (site.complete && site.type.isFloor && profession != Role.REPAIR) continue
            if (profession == Role.REPAIR && !site.complete) continue
            var candidate: Job? = null
            if (!site.complete && person.cargo == 0 && profession != Role.BUILD) {
                candidate = clearanceJob(person, access, site, profession)
            }
            if (profession == Role.HAUL || (profession == Role.BUILD && (!site.complete || legacyRepair))) {
                candidate = preferWork(candidate, siteJob(person, access, site, hauling = profession == Role.HAUL), access, reaction)
            } else if (profession == Role.REPAIR) {
                candidate = siteJob(person, access, site, hauling = false)
                    ?: siteJob(person, access, site, hauling = true)
            }
            if (site.complete) repairWork = preferWork(repairWork, candidate, access, reaction)
            else siteWork = preferWork(siteWork, candidate, access, reaction)
        }
        if (profession == Role.REPAIR && person.cargo == 0) {
            repairWork = preferWork(repairWork, trailRepairJob(person, access), access, reaction)
        }
        siteWork = preferWork(repairWork, siteWork, access, reaction)
        best = preferWork(siteWork, best, access, reaction)
        if (best == null && profession == Role.LUMBER) {
            val site = constructionNeedingWood(person, access)
            if (site != 0L) return economy.chopJob(person, access::distance, site)
        }
        return best
    }

    private fun trailRepairJob(person: Colonist, access: Routes): Job? {
        var nearest: Cell? = null
        var nearestDistance = Int.MAX_VALUE
        for (cell in map.markedTrails()) {
            if (!map.needsTrailRepair(cell) || economy.reservedStand(person, cell)) continue
            val distance = access.distance(cell)
            if (distance < 0) continue
            if (distance < nearestDistance || (distance == nearestDistance && cell < checkNotNull(nearest))) {
                nearest = cell
                nearestDistance = distance
            }
        }
        return nearest?.let { Job(Action.REPAIR_TRAIL, 0, null, it, 0) }
    }

    private fun preferWork(
        best: Job?,
        candidate: Job?,
        access: Routes,
        reaction: TradePolitics.Reaction.Kind?,
    ): Job? {
        if (reaction != null && best != null && candidate != null) {
            val currentWeight = trade.reactionWeight(reaction, best)
            val candidateWeight = trade.reactionWeight(reaction, candidate)
            if (candidateWeight != currentWeight) return if (candidateWeight > currentWeight) candidate else best
        }
        return closer(best, candidate, access)
    }

    private fun idleJob(person: Colonist): Job {
        val access = navigation.routesFrom(person.position)
        val underfoot = buildingAt(person.position)
        if (
            underfoot != null &&
                !underfoot.complete &&
                buildings.layout(underfoot.id).blocked.contains(person.position)
        ) {
            val layout: BuildingType.Layout = buildings.layout(underfoot.id)
            val exit =
                if (layout.door == null) constructionExit(person, layout, access) else layout.door
            if (exit != null) return Job(Action.MOVE, 0, null, exit, 0)
        }
        if (person.cargo > 0) {
            val drop = economy.putDownCargo(person, access::distance)
            return if (drop.action == Action.IDLE) drop else drop.withReason(JobReason.SECURE_CARGO)
        }
        for (site in buildings.all) {
            if ((site.type != BuildingType.CABIN && site.type != BuildingType.FAMILY_HOME) || !canRestAt(person, site)) continue
            val stand =
                availableStand(
                    person,
                    access,
                    restCells(site, person),
                )
            if (stand != null) return Job(Action.SHELTER, site.id, null, stand, 0)
        }
        return Job.IDLE
    }

    private fun restCells(site: Building, person: Colonist): List<Cell> {
        val inside = buildings.layout(site.id).inside
        val cells = if (site.type == BuildingType.FAMILY_HOME) inside.take(Population.FAMILY_PLACES) else inside
        return cells.filter { cell ->
            !buildings.dismantlingAt(cell) &&
                people.values.none { it.id != person.id && it.position == cell && population.infant(it.id) }
        }
    }

    private fun constructionExit(
        person: Colonist,
        layout: BuildingType.Layout,
        access: Routes,
    ): Cell? {
        val approach = layout.approach
        if (approach != null) return if (access.distance(approach) < 0) null else approach
        return constructionStand(person, access, layout)
    }

    private fun constructionStand(
        person: Colonist,
        access: Routes,
        layout: BuildingType.Layout,
    ): Cell? {
        if (layout.approach != null) return availableStand(person, access, layout.workStands)
        val stableStands: List<Cell> =
            layout.workStands
                .filter { cell: Cell ->
                    val neighbor = buildingAt(cell)
                    neighbor == null || !buildings.layout(neighbor.id).blocked.contains(cell)
                }
                .toList()
        val stand = availableStand(person, access, stableStands)
        return if (stand != null) stand else availableStand(person, access, layout.workStands)
    }

    private fun availableStand(person: Colonist, access: Routes, stands: List<Cell>): Cell? {
        var best: Cell? = null
        var nearest = Int.MAX_VALUE
        for (cell in stands) {
            val distance = access.distance(cell)
            if (distance >= 0 && distance < nearest && !economy.reservedStand(person, cell)) {
                best = cell
                nearest = distance
            }
        }
        return best
    }

    private fun clearanceJob(
        person: Colonist,
        access: Routes,
        site: Building,
        profession: Role,
    ): Job? {
        val layout: BuildingType.Layout = buildings.layout(site.id)
        if (profession == Role.LUMBER) {
            val treeCells: MutableList<Cell> = ArrayList<Cell>(layout.footprint)
            if (layout.approach != null) treeCells.add(layout.approach)
            return economy.chopJob(person, access::distance, site.id, treeCells)
        }
        var best: Job? = null
        if (profession == Role.GATHER) {
            val rockCells: MutableList<Cell> = ArrayList<Cell>(layout.footprint)
            if (layout.approach != null) rockCells.add(layout.approach)
            best = economy.quarryJob(person, access::distance, site.id, rockCells)
        }
        if (profession == Role.HAUL && !site.type.isFloor) {
            val stand = constructionStand(person, access, layout)
            val needed = unreservedMaterialNeeded(person, site)
            for (cell in layout.footprint) {
                best =
                    closer(
                        best,
                        economy.clearPile(
                            person,
                            access::distance,
                            cell,
                            stand,
                            site.id,
                            site.material(),
                            needed,
                        ),
                        access,
                    )
            }
        } else {
            for (cell in layout.footprint) {
                if (
                    (!site.type.isFloor || economy.hasBush(cell)) &&
                        economy.harvestProfession(cell) == profession &&
                        access.distance(cell) >= 0 &&
                        economy.canHarvest(person, cell, true)
                ) {
                    best = closer(best, Job(Action.HARVEST, site.id, null, cell, 0), access)
                }
            }
        }
        return best
    }

    private fun siteJob(person: Colonist, access: Routes, site: Building, hauling: Boolean): Job? {
        val stand = constructionStand(person, access, buildings.layout(site.id))
        if (stand == null) return null
        if (hauling) {
            return economy.transferJob(
                person,
                access::distance,
                stand,
                site.id,
                site.material(),
                unreservedMaterialNeeded(person, site),
                Economy.DEPOT_RANK + 1,
            )
        }
        val ready = person.cargo == 0 &&
            site.progress < site.suppliedWork() &&
                (site.progress + 1 < site.workNeeded() || !siteNeedsClearing(site.id))
        return if (ready) Job(Action.WORK, site.id, null, stand, 0) else null
    }

    private fun unreservedMaterialNeeded(person: Colonist, site: Building): Int =
        site.cost() - site.delivered - reservations.incoming(site.id, person.id)

    private fun constructionNeedingWood(person: Colonist, access: Routes): Long {
        var supply: Long = -1
        for (site in buildings.all) {
            val layout: BuildingType.Layout = buildings.layout(site.id)
            if (
                site.complete ||
                    site.material() != Resource.WOOD ||
                    site.delivered == site.cost() ||
                    layout.entrances().none { cell: Cell -> access.distance(cell) >= 0 }
            )
                continue
            if (supply < 0) supply = reachableConstructionWood(person, access)
            val missing = site.cost() - site.delivered
            if (supply < missing) return site.id
            supply -= missing.toLong()
        }
        return 0
    }

    private fun reachableConstructionWood(person: Colonist, access: Routes): Long {
        var supply = economy.reachableWood(access::distance, person.id)
        // Construction deliveries are already counted in their pile or carrier. Repairs use
        // separate wood.
        for (worker in people.values) {
            val job = worker.job
            val target = buildings[job.buildingId]
            if (
                job.transfers() &&
                    job.resource == Resource.WOOD &&
                    target != null &&
                    target.complete &&
                    access.distance(
                        if (job.action == Action.PICK_UP) job.source else worker.position
                    ) >= 0
            ) {
                supply -= job.units.toLong()
            }
        }
        return supply
    }

    private fun dismantlingStands(layout: BuildingType.Layout): List<Cell> {
        return layout.outsideStands().filter { cell: Cell -> !buildings.dismantlingAt(cell) }.toList()
    }

    private fun dismantleJob(person: Colonist, access: Routes, site: Building): Job? {
        val layout: BuildingType.Layout = buildings.layout(site.id)
        val stand = availableStand(person, access, dismantlingStands(layout))
        if (stand == null) return null
        if (
            buildings.dismantlingProgress[site.id] == site.definition.dismantleWork &&
                (layout.footprint.any { cell: Cell -> this.occupied(cell) } ||
                    salvageDrops(
                        site,
                        stand,
                    ) == null)
        )
            return null
        return Job(Action.DISMANTLE, site.id, null, stand, 0)
    }

    fun salvageMaterials(buildingId: Long): Map<Resource, Int> =
        salvageMaterials(buildings.requireSite(buildingId))

    private fun salvageMaterials(site: Building): Map<Resource, Int> {
        require(site.complete) { "Solo se pueden recuperar materiales de una obra terminada" }
        val layout: BuildingType.Layout = buildings.layout(site.id)
        val products = EnumMap<Resource, Int>(Resource::class.java)
        if (site.definition.salvage > 0) products[site.definition.material] = site.definition.salvage
        if (site.delivered > 0) products.merge(site.material(), site.delivered, Int::plus)
        if (site.type == BuildingType.COOP) {
            val eggs = checkNotNull(economy.plotAt(layout.inside.first())).units
            if (eggs > 0) products.merge(Resource.FOOD, eggs, Int::plus)
        }
        return products
    }

    private fun salvageDrops(site: Building, stand: Cell): Map<Cell, ItemStack>? =
        planReturns(stand, buildings.layout(site.id).footprint, salvageMaterials(site), site.importedWood)

    private fun hasSalvageSpace(site: Building, stands: List<Cell>): Boolean {
        val checked: MutableList<Cell> = ArrayList<Cell>()
        for (person in people.values) {
            val access = navigation.routesFrom(person.position)
            if (checked.any { cell: Cell -> access.distance(cell) >= 0 }) continue
            val stand = stands.firstOrNull { access.distance(it) >= 0 }
            if (stand == null) continue
            if (salvageDrops(site, stand) != null) return true
            checked.add(stand)
        }
        return false
    }

    private fun execute(person: Colonist, tick: Long): Colonist {
        var person = person
        val job = person.job
        if (job.physicalWork() && population.skipsPhysicalWork(person.id, tick)) return person
        if (job.action == Action.REPAIR_TRAIL && !canRepairTrail(person, job)) return person.assign(Job.IDLE)
        if (job.action == Action.WORK) {
            val site = buildings.requireSite(job.buildingId)
            if (site.complete && !canRepairBuilding(person, site)) return person.assign(Job.IDLE)
        }
        val emergency = job.reason.isEmergencyHarvest()
        val sharedRation = job.reason == JobReason.EMERGENCY_HARVEST
        if (emergency && !canContinueEmergencyHarvest(person, job)) {
            if (!sharedRation) return person.assign(Job.IDLE)
            return person
                .assign(Job.IDLE)
                .withMind(
                    person.mind.note(
                        Decision.RATION,
                        "Abandonó la recolección por hambre extrema o porque la fuente dejó de estar disponible.",
                    )
                )
        }
        if (population.infant(person.id) && job.action == Action.IDLE) return person
        val start = person.position
        val leavingBed = buildings.isBedFoot(start)
        val navigator = navigation.navigator(person.id)
        var goal = job.nextGoal()
        if (job.action == Action.IDLE) {
            if (!leavingBed) return person
            goal = Companion.restEntrance(navigation.routesFrom(start), buildings.layout(buildingAt(start)!!.id))
            if (goal == null) {
                navigator.clear()
                return person
            }
        }
        val bed = if (job.action == Action.REST) buildings[job.buildingId] else null
        if (job.action == Action.REST && !canRestAt(person, bed)) return resumePausedJob(person)
        val enteringBed = bed != null && bed.type == BuildingType.BED
        val pickup = job.reservation()?.pickup
        if (pickup != null && economy.view().piles[pickup]?.id != job.sourceStackId) return failRoute(person)
        if (job.action == Action.PICK_UP && (!routePassable(job.destination) ||
                !hasDeliverySpace(person, job, buildings[job.buildingId])))
            return failRoute(person)
        if (start != goal) {
            val destination = checkNotNull(goal)
            val result =
                navigator.find(start, destination) { cell ->
                    when {
                        enteringBed && cell == destination -> walkingCost(cell)
                        leavingBed && cell == start -> COLONIST_POINTS_PER_TICK
                        else -> colonistEntryCost(cell)
                    }
                }
            if (result == Navigator.Result.PENDING) return person
            if (result == Navigator.Result.UNREACHABLE) return failRoute(person)
        } else if (!enteringBed && !leavingBed && !routePassable(start)) {
            return failRoute(person)
        }
        if (
            job.action == Action.PICK_UP && navigation.routesFrom(job.sourceCell).distance(job.destination) < 0
        ) {
            return failRoute(person)
        }
        if (
            job.action == Action.CHOP &&
                job.buildingId != 0L &&
                !needsConstructionFelling(
                    person,
                    job,
                    navigation.routesFrom(start),
                )
        ) {
            return person.assign(Job.IDLE)
        }
        if (start != goal) return move(person, navigator)
        return when (job.action) {
            Action.SHELTER -> person
            Action.REST ->
                if (person.fatigue == 0)
                    resumePausedJob(person.withMind(person.mind.leaveRest(true)))
                else person

            Action.CHOP -> {
                if (!flock.isEmpty()) henDangers.add(
                    Flock.Danger(HenSnapshot.Reason.FELLING, listOf(checkNotNull(job.source)))
                )
                if (!economy.chop(checkNotNull(job.source), person.id)) return person
                navigationChanged()
                person
                    .assign(Job.IDLE)
                    .gainExperience(
                        Role.LUMBER,
                        catalog.deposits.getValue(ContentCatalog.Deposit.TREE).yield,
                    )
                    .learnFrom(job, seed, 1)
            }

            Action.QUARRY -> {
                if (!economy.quarry(checkNotNull(job.source), person.id)) return person
                navigationChanged()
                person
                    .assign(Job.IDLE)
                    .gainExperience(
                        Role.GATHER,
                        catalog.deposits.getValue(ContentCatalog.Deposit.ROCK).yield,
                    )
                    .learnFrom(job, seed, 1)
            }

            Action.HARVEST -> {
                val profession: Role = economy.harvestProfession(job.destination)
                val units: Int =
                    economy.harvest(job.destinationCell, person.id, job.buildingId != 0L, emergency)
                if (units < 0) return person
                if (sharedRation) {
                    person =
                        person.withMind(
                            person.mind.note(
                                Decision.RATION,
                                "Recolectó " + units + " raciones.",
                            )
                        )
                } else if (units > 0) {
                    person = person.withMind(person.mind.finishSubstitution(job.destinationCell))
                }
                val finished = person.assign(Job.IDLE)
                if (canWork(person.id)) finished.gainExperience(profession, units).learnFrom(job, seed, 1) else finished
            }

            Action.PICK_UP -> {
                val pickup = economy.takeUnits(job.sourceCell, job.units, carrying = true)
                trade.recordUnloading(person.id, job.sourceCell, pickup.importedWood, tick)
                person.carry(
                    job.resource,
                    job.units,
                    Job(
                        Action.DELIVER,
                        job.buildingId,
                        null,
                        job.destination,
                        job.units,
                        job.resource,
                        job.reason,
                    ),
                    pickup.importedWood,
                    pickup.id,
                )
            }

            Action.DELIVER -> {
                val importedWood = min(person.importedWood, job.units)
                if (!hasDeliverySpace(person, job, buildings[job.buildingId])) return person.assign(Job.IDLE)
                val stackId = if (person.cargo == job.units) person.cargoId else allocateStackId()
                if (job.reason == JobReason.INFANT_CARE) return feedInfant(person, job.buildingId, tick)
                if (trade.isTradeTransfer(job)) {
                    trade.stageRations(job, stackId, person.id)
                } else if (job.buildingId == 0L) {
                    if (
                        !economy.deliver(
                            job.destinationCell,
                            job.reservedResource,
                            job.units,
                            person.id,
                            importedWood,
                            stackId,
                        )
                    )
                        return person.assign(Job.IDLE)
                } else {
                    val site = buildings.requireSite(job.buildingId)
                    buildings.update(site.receive(job.units, importedWood, stackId))
                }
                person
                    .carry(job.resource, person.cargo - job.units, Job.IDLE, person.importedWood - importedWood)
                    .gainExperience(Role.HAUL, job.units)
                    .learnFrom(job, seed, 1)
            }

            Action.EAT -> {
                economy.takeUnits(job.destinationCell, job.units, carrying = false)
                resumePausedJob(resolveSharing(person, true, tick).finishMeal())
            }

            Action.WORK -> work(person, tick)
            Action.REPAIR_TRAIL -> {
                map.repairTrail(job.destinationCell)
                person.assign(Job.IDLE).gainExperience(Role.REPAIR, 1).learnFrom(job, seed, 1)
            }
            Action.DISMANTLE -> dismantle(person)
            Action.MOVE -> when (job.reason) {
                JobReason.BURIAL -> burials.arrive(person, tick)
                JobReason.MILITARY_DEFENSE -> person
                else -> person.assign(Job.IDLE)
            }
            Action.IDLE -> person.assign(Job.IDLE)
        }
    }

    private fun failRoute(person: Colonist): Colonist {
        var person = person
        val job = person.job
        if (job.action == Action.EAT) person = resolveSharing(person, false, 0)
        if (job.reason == JobReason.EMERGENCY_HARVEST) {
            person =
                person.withMind(
                    person.mind.note(Decision.RATION, "Perdió la ruta a la fuente de comida.")
                )
        }
        if (job.action == Action.REST && !person.mind.duty.resting) {
            person =
                person.withMind(
                    person.mind.note(Decision.REST, "Perdió la ruta a la plaza de descanso.")
                )
        }
        if (job.action.interruptsWork()) return resumePausedJob(person)
        if (job.reason == JobReason.INFANT_CARE && person.cargo > 0) {
            returnResidentCargo(person)
            return person.carry(null, 0, Job.IDLE)
        }
        return person.assign(Job.IDLE).learnFrom(job, seed, -1)
    }

    private fun resolveSharing(eater: Colonist, ate: Boolean, tick: Long): Colonist {
        var eater = eater
        if (eater.mind.keptMealTick != 0L) {
            val own = checkNotNull(eater.scarcity.lastDecision)
            val other = people[own.otherId]
            val otherHungrier = other != null && other.hunger > eater.hunger
            eater = eater.withMind(eater.mind.settleOwnRation(ate, otherHungrier, tick))
            if (
                ate && other != null && own.otherHungrier && other.hunger >= ColonySnapshot.HUNGER_CRITICAL &&
                    withinTwoWalkableSteps(other.position, eater.position)
            ) {
                social.recordFoodGesture(other.id, eater.id, tick, FoodGesture.Kind.WITNESSED_RATION_KEPT)
            }
        }
        for (giver in people.values) {
            val decision = giver.scarcity.lastDecision
            if (
                decision != null &&
                    decision.status == RationDecision.Status.PENDING &&
                    decision.otherId == eater.id &&
                    decision.ration == eater.job.destination
            ) {
                val resolved =
                    giver
                        .withScarcity(giver.scarcity.withDecision(decision.resolveShare(ate)))
                        .withMind(giver.mind.resolveShare(ate))
                people.put(giver.id, if (ate) resolved.learnFromSharing(seed) else resolved)
                if (!ate) return eater
                social.recordFoodGesture(eater.id, giver.id, tick, FoodGesture.Kind.RECEIVED_RATION)
                return eater.receiveShare(giver.id, seed, tick)
            }
        }
        return eater
    }

    private fun resumePausedJob(person: Colonist): Colonist {
        var person = person
        val paused = person.pausedJob
        var next: Job = Job.IDLE
        if (canReserveAgain(person, paused)) {
            val access = navigation.routesFrom(person.position)
            if (!reachable(paused, access)) {
                person = person.learnFrom(paused, seed, -1)
            } else if (
                paused.action != Action.CHOP ||
                    paused.buildingId == 0L ||
                    needsConstructionFelling(
                        person,
                        paused,
                        access,
                    )
            ) {
                next = paused
            }
        }
        if (paused.reason == JobReason.EMERGENCY_HARVEST && next.action == Action.IDLE) {
            person =
                person.withMind(
                    person.mind.note(
                        Decision.RATION,
                        "No pudo retomar la recolección de emergencia.",
                    )
                )
        }
        return person.assign(next)
    }

    private fun canReserveAgain(person: Colonist, job: Job): Boolean {
        val site = buildings[job.buildingId]
        if (job.buildingId != 0L && site == null && job.reason != JobReason.INFANT_CARE) return false
        return when (job.action) {
            Action.CHOP ->
                economy.canFell(person, job.sourceCell, job.buildingId) &&
                    !economy.reservedStand(person, job.destinationCell)

            Action.QUARRY ->
                economy.canQuarry(person, job.sourceCell, job.buildingId) &&
                    !economy.reservedStand(person, job.destinationCell)

            Action.HARVEST ->
                if (job.reason.isEmergencyHarvest())
                    canContinueEmergencyHarvest(person, job)
                else economy.canHarvest(person, job.destinationCell, site != null)

            Action.PICK_UP ->
                person.cargo == 0 &&
                    economy.availableUnits(
                        job.sourceCell,
                        job.resource,
                        person.id,
                    ) >= job.units &&
                    hasDeliverySpace(person, job, site)

            Action.DELIVER ->
                person.cargoType == job.resource &&
                    person.cargo >= job.units &&
                    hasDeliverySpace(
                        person,
                        job,
                        site,
                    )

            Action.WORK ->
                site != null &&
                    (!site.complete || canRepairBuilding(person, site)) &&
                    !buildings.isDismantling(site) &&
                    !construction.hasOtherLayerWork(site) &&
                    site.progress < site.suppliedWork() &&
                    !economy.reservedStand(
                        person,
                        job.destinationCell,
                    )

            Action.REPAIR_TRAIL -> canRepairTrail(person, job) && !economy.reservedStand(person, job.destinationCell)

            Action.DISMANTLE ->
                site != null &&
                    buildings.isDismantling(site) &&
                    dismantlingStands(buildings.layout(site.id)).contains(job.destination) &&
                    !economy.reservedStand(person, job.destinationCell)

            Action.SHELTER ->
                site != null &&
                    site.complete &&
                    !buildings.isDismantling(site) &&
                    !economy.reservedStand(
                        person,
                        job.destinationCell,
                    )

            Action.MOVE -> true
            Action.IDLE,
            Action.EAT,
            Action.REST -> false
        }
    }

    private fun canRepairTrail(person: Colonist, job: Job): Boolean =
        person.role == Role.REPAIR && map.needsTrailRepair(job.destinationCell)

    private fun canRepairBuilding(person: Colonist, site: Building): Boolean =
        person.role == Role.REPAIR || (!site.type.isFloor && buildings.all.none(::isRepairWorkshop))

    private fun canContinueEmergencyHarvest(person: Colonist, job: Job): Boolean {
        if (job.reason == JobReason.EMERGENCY_HARVEST &&
            person.hunger !in ColonySnapshot.HUNGER_CRITICAL until RationDecision.KEEP_HUNGER
        ) return false
        return canHarvestInEmergency(person, job.destinationCell)
    }

    private fun hasDeliverySpace(person: Colonist, job: Job, site: Building?): Boolean {
        if (job.reason == JobReason.INFANT_CARE) {
            return population.infant(job.buildingId) && people[job.buildingId]?.position == job.destination
        }
        if (trade.isTradeTransfer(job)) return trade.canCarryRations(person, job)
        if (site == null)
            return economy.deliverySpace(job.destinationCell, job.resource, person.id) >= job.units
        return (!site.complete || site.needsRepair()) &&
            !buildings.isDismantling(site) &&
            !construction.hasOtherLayerWork(site) &&
            job.resource == site.material() &&
            unreservedMaterialNeeded(
                person,
                site,
            ) >= job.units &&
            !economy.reservedStand(person, job.destinationCell)
    }

    private fun needsConstructionFelling(person: Colonist, job: Job, access: Routes): Boolean {
        val site = buildings[job.buildingId]
        return site != null &&
            !site.complete &&
            (buildings.layout(site.id).needsClearingAt(job.source) ||
                constructionNeedingWood(person, access) != 0L)
    }

    private fun work(person: Colonist, tick: Long): Colonist {
        val site: Building = buildings.requireSite(person.job.buildingId)
        if (site.progress >= site.suppliedWork()) return person.assign(Job.IDLE)
        if (!site.complete && site.progress + 1 == site.workNeeded()) {
            val layout: BuildingType.Layout = buildings.layout(site.id)
            if (siteNeedsClearing(site.id)) return person.assign(Job.IDLE)
            if (people.values.any { p: Colonist -> mustVacate(layout, p.position) }) return person
            val closingCells = henClosingCells(site)
            if (flock.anyAt(closingCells::contains) || closingCells.any(trade::soldierAt)) return person
            if (!site.type.isFloor)
                layout.footprint.forEach({ cell: Cell -> economy.removeStockpile(cell) })
            buildings.activateFootprint(layout)
        }
        val next = site.work()
        buildings.update(next)
        trade.recordConstruction(person.id, site, next, tick)
        if (!site.complete && next.complete) {
            buildings.layout(site.id).footprint.forEach(map::clearWear)
            if (site.type.isFloor) minimumEntryCost = minimumColonistEntryCost()
            navigationChanged()
            cancelJobs({ job: Job ->
                (job.action == Action.CHOP ||
                    job.action == Action.HARVEST ||
                    job.action == Action.QUARRY) && job.buildingId == site.id
            })
            if (site.layout().door != null) buildings.setDoorState(site.id, DoorState.CLOSED)
            if (site.type == BuildingType.COOP) {
                val layout = buildings.layout(site.id)
                economy.addCoop(layout.inside.first())
                flock.house(site.id, layout, reserveIds)
            }
        }
        val profession = if (site.complete && person.role == Role.REPAIR) Role.REPAIR else Role.BUILD
        val experienced = person.gainExperience(profession, 1)
        return if (next.progress >= next.suppliedWork())
            experienced.assign(Job.IDLE).learnFrom(person.job, seed, 1)
        else experienced
    }

    private fun dismantle(person: Colonist): Colonist {
        var person = person
        val work = person.job
        val site: Building = buildings.requireSite(work.buildingId)
        var progress: Int = buildings.dismantlingProgress[site.id]!!
        if (progress < site.definition.dismantleWork) {
            if (!flock.isEmpty()) henDangers.add(
                Flock.Danger(HenSnapshot.Reason.DISMANTLING, buildings.layout(site.id).footprint)
            )
            buildings.setDismantlingProgress(site.id, ++progress)
            person = person.gainExperience(Role.BUILD, 1)
            if (progress < site.definition.dismantleWork) return person
        }
        if (buildings.layout(site.id).footprint.any { cell: Cell -> this.occupied(cell) })
            return person.assign(Job.IDLE)
        val drops = salvageDrops(site, person.position)
        if (drops == null) return person.assign(Job.IDLE)
        cancelJobs({ job: Job -> job.buildingId == site.id })
        economy.depositReturns(drops, site.material(), site.materialId)
        removeBuilding(site)
        return person.assign(Job.IDLE).learnFrom(work, seed, 1)
    }

    data class Activity(
        val description: String,
        val reason: String,
        val lacksFood: Boolean,
        val lacksBed: Boolean,
    )

    fun activity(person: Colonist): String {
        val activity = activityDetails(person)
        var description = activity.description
        if (!activity.reason.isEmpty()) description += "\n" + activity.reason
        if (activity.lacksFood) description += "\nSin comida accesible"
        if (activity.lacksBed) description += "\nSin cama accesible"
        return description
    }

    fun activityDetails(person: Colonist): Activity {
        val job = person.job
        val site = buildings[job.buildingId]
        val target = if (site == null) "acopio" else site.type.label.lowercase()
        val activity =
            when (job.action) {
                Action.CHOP ->
                    if (person.position == job.destination)
                        (if (site == null) "Talando un árbol" else "Talando para la obra")
                    else
                        (if (site == null) "Caminando al árbol" else "Buscando madera para la obra")

                Action.HARVEST -> {
                    if (site != null) {
                        "Despejando cultivos y arbustos de la obra"
                    } else {
                        val plot = economy.plotAt(job.destination)
                        if (job.reason == JobReason.FOOD_SHORTAGE && person.position != job.destination)
                            "Buscando comida"
                        else if (plot == null) "Recolectando bayas"
                        else
                            when (plot.kind) {
                                FoodPlot.Kind.VEGETABLE -> "Cosechando lechuga"
                                FoodPlot.Kind.ORCHARD -> "Cosechando manzanas"
                                FoodPlot.Kind.COOP -> "Recogiendo huevos"
                            }
                    }
                }

                Action.QUARRY ->
                    if (person.position == job.destination) "Extrayendo piedra"
                    else "Caminando a la roca"
                Action.PICK_UP -> "Buscando " + job.units + " de " + job.reservedResource.label
                Action.DELIVER ->
                    "Llevando " + job.units + " de " + job.reservedResource.label + " · " + target
                Action.EAT -> "Yendo a comer"
                Action.REST -> if (person.inBed()) "Durmiendo" else "Yendo a dormir"
                Action.WORK -> (if (site!!.complete) "Reparando " else "Construyendo ") + target
                Action.REPAIR_TRAIL -> "Manteniendo el sendero"
                Action.DISMANTLE -> "Desmontando " + target
                Action.MOVE -> if (job.reason == JobReason.BURIAL) "Atendiendo un entierro" else "Despejando la obra"
                Action.SHELTER -> when (job.reason) {
                    JobReason.STUDYING -> if (person.position == job.destination) "En clase" else "Yendo a la escuela"
                    JobReason.TEACHING -> if (person.position == job.destination) "Enseñando" else "Yendo a enseñar"
                    else -> if (person.position == job.destination) "En la cabaña · " + waiting(person)
                    else "Yendo al refugio"
                }

                Action.IDLE -> when {
                    population.infant(person.id) -> "Recibe cuidados de su familia"
                    population.schoolAge(person.id) -> "Fuera de clase"
                    !population.adult(person.id) -> "Menor a cargo de su familia"
                    else -> waiting(person)
                }
            }
        val lacksFood =
            person.hunger >= ColonySnapshot.HUNGER_CRITICAL &&
                job.action != Action.EAT &&
                !job.reason.isEmergencyHarvest()
        val lacksBed =
            person.fatigue >= ColonySnapshot.FATIGUE_REST_THRESHOLD &&
                !job.action.interruptsWork() &&
                restJob(person) == null
        return Activity(activity, choiceReason(job), lacksFood, lacksBed)
    }

    private fun choiceReason(job: Job): String {
        val verb =
            when (job.action) {
                Action.CHOP -> "talar"
                Action.HARVEST ->
                    if (economy.harvestProfession(job.destination) == Role.FARM) "cosechar"
                    else "recolectar"
                Action.QUARRY -> "extraer piedra"
                Action.PICK_UP,
                Action.DELIVER -> "transportar"
                Action.WORK ->
                    if (buildings.requireSite(job.buildingId).complete) "reparar" else "construir"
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

    private fun waiting(person: Colonist): String {
        for (site in buildings.all) {
            if (
                !buildings.isDismantling(site) &&
                    (!site.complete || site.needsRepair()) &&
                    site.cost() > site.delivered
            ) {
                val missing = site.cost() - site.delivered
                return (if (missing == 1) "Falta " else "Faltan ") +
                    missing +
                    " de " +
                    site.material().label
            }
        }
        return if (person.role == Role.HAUL) "Espera recursos o espacio de acopio"
        else "Espera una tarea disponible"
    }

    companion object {
        private const val MAX_EMERGENCY_TRAVEL = 20

        private fun hasChosenWork(person: Colonist): Boolean {
            return person.job.reason.chosenWork() || person.pausedJob.reason.chosenWork()
        }

        private fun hasEmergencyHarvest(person: Colonist): Boolean {
            return person.job.reason == JobReason.EMERGENCY_HARVEST ||
                person.pausedJob.reason == JobReason.EMERGENCY_HARVEST
        }

        private fun lastResolvedDispute(person: Colonist): Long {
            val decision = person.scarcity.lastDecision
            if (decision == null) return 0
            return when (decision.status) {
                RationDecision.Status.KEPT,
                RationDecision.Status.SHARED -> decision.tick
                RationDecision.Status.PENDING,
                RationDecision.Status.CANCELLED -> 0
            }
        }

        private fun hasPendingShare(person: Colonist): Boolean {
            val decision = person.scarcity.lastDecision
            return decision != null && decision.status == RationDecision.Status.PENDING
        }

        private fun needsMeal(person: Colonist): Boolean {
            return person.hunger >= ColonySnapshot.HUNGER_CRITICAL &&
                person.job.action != Action.EAT
        }

        private fun hasFoodPickup(person: Colonist): Boolean {
            return person.job.action == Action.PICK_UP && person.job.resource == Resource.FOOD
        }

        private fun restEntrance(access: Routes, layout: BuildingType.Layout): Cell? {
            return layout.bedEntrances()
                .filter { cell: Cell -> access.distance(cell) >= 0 }
                .minByOrNull(access::distance)
        }

        private fun closer(best: Job?, candidate: Job?, access: Routes): Job? {
            if (candidate == null) return best
            if (
                best == null ||
                    access.distance(candidate.nextGoal()) < access.distance(best.nextGoal())
            )
                return candidate
            return best
        }

        private fun reachable(job: Job, access: Routes): Boolean {
            return access.distance(job.destination) >= 0 &&
                (job.action != Action.PICK_UP || access.distance(job.source) >= 0)
        }

        private fun mustVacate(layout: BuildingType.Layout, cell: Cell): Boolean {
            return layout.blocked.contains(cell) || cell == layout.door
        }
    }
}
