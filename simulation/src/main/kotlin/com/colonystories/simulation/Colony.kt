package com.colonystories.simulation

import com.colonystories.economy.internal.Economy
import com.colonystories.economy.internal.FoodPlot
import com.colonystories.economy.internal.ItemStack
import com.colonystories.economy.internal.Resource
import com.colonystories.economy.internal.Rock
import com.colonystories.economy.internal.Stockpile
import com.colonystories.simulation.ColonySnapshot.Action
import com.colonystories.simulation.ColonySnapshot.Building
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.ColonySnapshot.DoorState
import com.colonystories.simulation.ColonySnapshot.Job
import com.colonystories.simulation.ColonySnapshot.JobReason
import com.colonystories.simulation.ColonySnapshot.PendingReturn
import com.colonystories.simulation.ColonySnapshot.ProfessionInterest
import com.colonystories.simulation.ColonySnapshot.Role
import com.colonystories.simulation.MindState.Decision
import com.colonystories.simulation.RationDecision.Evaluation
import com.colonystories.simulation.Relationship.Direction
import com.colonystories.simulation.Relationship.FoodGesture
import com.colonystories.simulation.WorldCalendar.Day
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.EnumMap
import java.util.HashMap
import java.util.HashSet
import java.util.List.copyOf as immutableList
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Player designations and the physical work cycle. Only the simulation thread writes here. */
class Colony
internal constructor(
    private val map: WorldMap,
    private val width: Int,
    private val height: Int,
    private val seed: Long,
    state: ColonySnapshot,
    private val reserveIds: (Int) -> Long,
) {
    private val economy: Economy
    private val flock: Flock
    private val buildings = TreeMap<Long, Building>()
    private val people = TreeMap<Long, Colonist>()
    private val professionSlots: MutableMap<Role, Int> = EnumMap<Role, Int>(Role::class.java)
    private val layouts: MutableMap<Long, BuildingType.Layout> =
        HashMap<Long, BuildingType.Layout>()
    private val buildingIds: MutableMap<Cell, Long> = HashMap<Cell, Long>()
    private val floorIds: MutableMap<Cell, Long> = HashMap<Cell, Long>()
    private val doors: MutableMap<Long, DoorState> = TreeMap<Long, DoorState>()
    private val dismantling: MutableMap<Long, Int> = TreeMap<Long, Int>()
    private val pendingReturns: MutableList<PendingReturn> = ArrayList<PendingReturn>()
    private val doorsUsedThisTick: MutableSet<Long> = HashSet<Long>()
    private val henDangers = mutableListOf<Flock.Danger>()
    private val blocked: MutableSet<Cell> = HashSet<Cell>()
    private val routes = LinkedHashMap<Cell, Routes>(ROUTE_CACHE_SIZE, .75f, true)
    private var routeCosts: Routes.Costs? = null
    private val navigators: MutableMap<Long, Navigator> = TreeMap<Long, Navigator>()
    private val relationships = state.relationships.toMutableMap()
    private var lastConversation = state.lastConversation
    private val chronicle = kotlin.collections.ArrayDeque(state.chronicle)
    private var tradePact = state.tradePact
    private var tradePolitics = state.tradePolitics
    private var rooms: Rooms? = null

    init {
        economy =
            Economy(
                state,
                width,
                height,
                people.values,
                buildings.values,
                { cell: Cell -> this.buildingAt(cell) },
                { site: Building -> layouts.get(site.id)!!.inside },
                { site: Building -> this.isDismantling(site) },
            )
        for (site in state.buildings) {
            addBuilding(site)
            if (site.complete) blocked.addAll(layouts.get(site.id)!!.blocked)
        }
        val trailDistances = map::trailDistances
        for (person in state.colonists) {
            people.put(person.id, person)
            navigators.put(person.id, Navigator(state.navigation.get(person.id), trailDistances))
        }
        professionSlots.putAll(state.professionSlots)
        doors.putAll(state.doors)
        dismantling.putAll(state.dismantling)
        pendingReturns.addAll(state.pendingReturns)
        flock = Flock(
            width, height, state,
            { cell -> movementTicks(cell, canOpenDoors = false) },
            ::forageCapacity,
            { id -> buildings[id]?.takeUnless(::isDismantling)?.let { layouts.getValue(id) } },
            economy::nestHasSpace,
            economy::depositEgg,
        )
    }

    fun snapshot(): ColonySnapshot {
        val resources = economy.view()
        val navigation: MutableMap<Long, NavigationSnapshot> = TreeMap<Long, NavigationSnapshot>()
        navigators.forEach { (id: Long, navigator: Navigator?) ->
            val state = navigator!!.snapshot()
            if (state != null) navigation.put(id, state)
        }
        return ColonySnapshot(
            resources.trees,
            resources.bushes,
            resources.piles,
            resources.stockpiles,
            immutableList(buildings.values),
            immutableList(people.values),
            resources.foodPlots,
            professionSlots,
            resources.rocks,
            doors,
            dismantling,
            pendingReturns,
            navigation,
            relationships,
            lastConversation,
            chronicle,
            flock.snapshots(),
            flock.consumedForage(),
            tradePact,
            tradePolitics,
        )
    }

    data class TradeOffer(val freeRations: Int, val pact: TradePact?, val canVote: Boolean)

    fun tradeOffer(postId: Long): TradeOffer {
        val post = buildings[postId]
        val pact = tradePact
        if (post == null || post.type != BuildingType.TRADE_POST || !post.complete ||
            isDismantling(post) || !routePassable(post.origin)
        ) return TradeOffer(0, pact, false)

        val free = freeDepotRations(post.origin)
        val canVote = free >= TradePact.RATIONS && (pact == null || pact.received) &&
            anyoneCanReach(listOf(post.origin))
        return TradeOffer(free, pact, canVote)
    }

    private fun freeDepotRations(origin: Cell): Int {
        val access = routesFrom(origin)
        return buildings.values.sumOf { depot ->
            if (depot.type != BuildingType.DEPOT || !depot.complete || isDismantling(depot)) 0
            else layouts.getValue(depot.id).inside.sumOf { cell ->
                if (access.distance(cell) < 0) 0 else economy.availableUnits(cell, Resource.FOOD, 0)
            }
        }
    }

    internal fun voteOnTrade(postId: Long, reserve: Int, tick: Long): TradePolitics.Vote? {
        val offer = tradeOffer(postId)
        if (!offer.canVote || reserve !in 0..(offer.freeRations - TradePact.RATIONS)) return null
        val ballots = people.values.map { person ->
            val memory = tradePolitics.lastReaction(person.id)
                ?.takeIf { tick - it.tick < TradePolitics.REACTION_MEMORY }?.kind
            val hungry = if (person.hunger >= ColonySnapshot.HUNGER_CRITICAL) 1 else 0
            val foodConcern = 1 + person.generosity(seed) + person.scarcity.hungerPenalty(tick) + hungry
            val buildingInterest = person.role == Role.BUILD ||
                person.job.action == Action.WORK || person.pausedJob.action == Action.WORK
            TradePolitics.Ballot(person.id, foodConcern, buildingInterest, memory)
        }
        val vote = TradePolitics.Vote(tick, reserve, ballots)
        if (tradePolitics.votes.lastOrNull() != vote) tradePolitics = tradePolitics.withVote(vote)
        if (vote.approved) tradePact = TradePact(postId, reserve = reserve)
        return vote
    }

    fun cancelTrade(postId: Long): Boolean {
        val pact = tradePact ?: return false
        if (pact.postId != postId || pact.arrivalTick != null) return false
        cancelJobs { job -> job.isTradeTransfer(postId) }
        tradePact = null
        if (pact.stagedRations > 0) {
            val cell = buildings.getValue(postId).origin
            if (!economy.deliver(cell, Resource.FOOD, pact.stagedRations, 0)) {
                val pending = PendingReturn(cell, Resource.FOOD, pact.stagedRations)
                if (!tryReturn(pending)) pendingReturns.add(pending)
            }
        }
        return true
    }

    private fun Job.isTradeTransfer(postId: Long): Boolean =
        buildingId == postId && transfers() && resource == Resource.FOOD

    private fun remainingTradeRations(pact: TradePact, personId: Long): Int {
        var remaining = TradePact.RATIONS - pact.stagedRations
        for (other in people.values) {
            if (other.id == personId) continue
            if (other.job.isTradeTransfer(pact.postId)) remaining -= other.job.units
            val paused = other.pausedJob
            if (paused.action == Action.DELIVER && paused.isTradeTransfer(pact.postId)) {
                remaining -= paused.units
            }
        }
        return remaining
    }

    private fun tradeJob(person: Colonist, access: Routes): Job? {
        val pact = tradePact ?: return null
        if (pact.arrivalTick != null || person.cargo != 0) return null
        val destination = buildings.getValue(pact.postId).origin
        if (access.distance(destination) < 0) return null
        val remaining = remainingTradeRations(pact, person.id)
        if (remaining <= 0) return null
        val requested = min(remaining, freeDepotRations(destination) - pact.reserve)
        return economy.transferJob(
            person, access::distance, destination, pact.postId, Resource.FOOD,
            requested, 3, economy::isDepotStorage,
        )
    }

    private fun advanceTrade(tick: Long) {
        val pact = tradePact ?: return
        if (pact.received || pact.stagedRations != TradePact.RATIONS) return
        val destination = buildings.getValue(pact.postId).origin
        if (!routePassable(destination)) return
        val arrival = pact.arrivalTick
        if (arrival == null) {
            if (freeDepotRations(destination) >= pact.reserve) {
                tradePact = pact.dispatch(tick)
                tradePolitics = tradePolitics.withDeparture(TradePolitics.Departure(tick, destination))
            }
            return
        }
        if (tick >= arrival && economy.deliver(destination, Resource.WOOD, TradePact.WOOD, 0, TradePact.WOOD)) {
            tradePact = pact.copy(received = true)
        }
    }

    private fun reactToFoodShortage(person: Colonist, tick: Long, access: Routes) {
        if (person.hunger < ColonySnapshot.HUNGER_CRITICAL + 20) return
        val departure = tradePolitics.lastDeparture ?: return
        if (tick - departure.tick > TradePolitics.HUNGER_WINDOW ||
            access.distance(departure.post) < 0
        ) return
        val kind = TradePolitics.Reaction.Kind.ANGER
        if (tradePolitics.reactions.any { it.colonistId == person.id && it.kind == kind && it.tick >= departure.tick }) {
            return
        }
        tradePolitics = tradePolitics.withReaction(TradePolitics.Reaction(tick, person.id, kind))
    }

    private fun updateJob(previous: Colonist, next: Colonist): Colonist {
        if (previous.job != next.job) navigators.get(previous.id)!!.clear()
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
        if (!professionSlots.isEmpty() || person == null || person.role == role) return false
        people.put(id, updateJob(person, person.changeRole(role)))
        return true
    }

    fun setProfessionSlots(role: Role, slots: Int): Boolean {
        require(role != Role.FREE && slots >= 0) { "Cupo de oficio inválido" }
        if (professionSlots.isEmpty()) {
            // Start from the existing assignments when a player edits the first quota in an older
            // save.
            if (slots == occupiedSlots(role)) return false
            for (person in people.values) {
                if (person.role != Role.FREE)
                    professionSlots.merge(
                        person.role,
                        1,
                    ) { a: Int, b: Int ->
                        Integer.sum(a, b)
                    }
            }
        } else if (slots == professionSlots.getOrDefault(role, 0)) {
            return false
        }
        if (slots == 0) professionSlots.remove(role) else professionSlots.put(role, slots)

        people.values
            .filter { it.role == role }
            .sortedByDescending { professionFit(it, role) }
            .drop(slots)
            .forEach { person -> people[person.id] = person.takeProfession(Role.FREE) }
        fillProfessionVacancies()
        return true
    }

    private fun occupiedSlots(role: Role): Int = people.values.count { it.role == role }

    private fun professionFit(person: Colonist, role: Role): Long {
        val interest: ProfessionInterest = person.professionInterests(seed).get(role)!!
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

    private data class WorkChoice(
        val job: Job,
        val profession: Role,
        val interest: Int,
        val duty: Int,
        val hunger: Int,
        val substitution: Int,
        val reactionPoints: Int,
        val experience: Int,
        val distance: Int,
    ) {
        fun score(): Int {
            return interest + duty + hunger + substitution + reactionPoints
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

    private fun fillProfessionVacancies() {
        while (true) {
            var best: ProfessionCandidate? = null
            for (entry in professionSlots.entries) {
                val role: Role = entry.key
                if (occupiedSlots(role) >= entry.value) continue
                for (person in people.values) {
                    if (person.role != Role.FREE) continue
                    val access = routesFrom(person.position)
                    val work = availableWork(person, role, access)
                    val distance =
                        if (work == null) Int.MAX_VALUE else access.distance(work.nextGoal())
                    val candidate =
                        ProfessionCandidate(person, role, professionFit(person, role), distance)
                    if (candidate.comesBefore(best)) best = candidate
                }
            }
            if (best == null) return
            people.put(best.person.id, best.person.takeProfession(best.role))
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
            ) < Rock.YIELD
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

    fun addStockpile(cell: Cell, filter: Stockpile = Stockpile.WOOD): Boolean {
        if (
            !economy.addStockpile(
                cell,
                filter,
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

    fun buildingAt(cell: Cell?): Building? {
        val id = buildingIds.get(cell)
        return if (id == null) null else buildings.get(id)
    }

    fun floorAt(cell: Cell?): Building? {
        val id = floorIds.get(cell)
        return if (id == null) null else buildings.get(id)
    }

    private fun occupancy(type: BuildingType): MutableMap<Cell, Long> {
        return if (type.isFloor) floorIds else buildingIds
    }

    private fun addBuilding(site: Building) {
        val layout = site.layout()
        buildings.put(site.id, site)
        layouts.put(site.id, layout)
        for (cell in layout.footprint) occupancy(site.type).put(cell, site.id)
    }

    data class Placement(val problem: Cell?, val reason: String) {
        fun valid(): Boolean {
            return problem == null
        }
    }

    fun preview(type: BuildingType, origin: Cell, rotation: Int): Placement {
        val proposal = type.layout(origin, rotation)
        val ground = previewGround(type, proposal.footprint)
        if (!ground.valid()) return ground
        if (type.isFloor) return previewFloor(origin)
        val approach = proposal.approach
        if (approach != null) {
            val facing = buildingAt(approach)?.let { layouts.getValue(it.id) }
            if (facing != null && facing.approach == proposal.door && facing.door == approach)
                return Placement(approach, "Las dos entradas quedarían cerradas")
        }
        val doorSides =
            if (type == BuildingType.DOOR) doorSides(origin, rotation) else emptyList()
        return previewAccess(
            proposal.footprint,
            proposal.blocked,
            entrances(proposal),
            approach ?: origin,
            approach = approach,
            doorSides = doorSides,
        )
    }

    fun previewRoom(room: RoomPlan, door: Cell?): Placement {
        if (!map.contains(room.min.x, room.min.y)) return Placement(room.min, "Fuera del mapa")
        if (!map.contains(room.max.x, room.max.y)) return Placement(room.max, "Fuera del mapa")
        if (room.max.x - room.min.x < 2 || room.max.y - room.min.y < 2)
            return Placement(
                room.min,
                "Dibujá al menos 3 × 3 casillas",
            )
        val perimeter = room.perimeter()
        val ground = previewGround(BuildingType.WALL, perimeter)
        if (!ground.valid() || door == null) return ground
        val rotation = room.doorRotation(door)
        if (rotation < 0) return Placement(door, "Elegí un lado del cuarto entre las esquinas")
        val walls = perimeter.filter { it != door }
        return previewAccess(
            perimeter,
            walls,
            listOf(door),
            door,
            doorSides = doorSides(door, rotation),
            wallPieces = walls,
        )
    }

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

    fun previewTrace(
        type: BuildingType,
        from: Cell,
        to: Cell,
        shape: TraceShape = TraceShape.defaultFor(type),
    ): Trace {
        require(!(!type.isFloor && (type != BuildingType.WALL || shape != TraceShape.LINE))) {
            "Trazado inválido"
        }
        if (!contains(from))
            return Trace(mutableListOf<Cell>(), 0, Placement(from, "Fuera del mapa"))
        if (!contains(to)) return Trace(mutableListOf<Cell>(), 0, Placement(to, "Fuera del mapa"))
        if (shape == TraceShape.FILL && !openForFloorFill(to)) {
            var reason = previewGround(type, listOf(to)).reason
            if (reason.isEmpty()) reason = "Elegí suelo libre para rellenar"
            return Trace(mutableListOf<Cell>(), 0, Placement(to, reason))
        }
        val cells =
            when (shape) {
                TraceShape.LINE -> lineCells(type, from, to)
                TraceShape.AREA -> areaCells(from, to)
                TraceShape.FILL -> fillCells(to)
            }
        var placement = Placement(null, "")
        if (!cells.isEmpty())
            placement = if (type.isFloor) previewFloorTrace(cells) else previewWallTrace(cells)
        return Trace(cells, cells.size * type.materialUnits, placement)
    }

    private fun lineCells(type: BuildingType, from: Cell, to: Cell): MutableList<Cell> {
        val horizontal = abs(to.x - from.x)
        val vertical = abs(to.y - from.y)
        val end = if (horizontal >= vertical) Cell(to.x, from.y) else Cell(from.x, to.y)
        val dx = Integer.compare(end.x, from.x)
        val dy = Integer.compare(end.y, from.y)
        val anchor = if (type.isFloor) floorAt(from) else buildingAt(from)
        val reuseAnchor = anchor != null && anchor.type == type && !isDismantling(anchor)
        val cells: MutableList<Cell> = ArrayList<Cell>()
        if (!reuseAnchor) cells.add(from)
        var cell = from
        while (cell != end) {
            cell = cell.plus(dx, dy)
            cells.add(cell)
        }
        return cells
    }

    private fun fillCells(start: Cell): MutableList<Cell> {
        val cells: MutableList<Cell> = ArrayList<Cell>()
        val visited: MutableSet<Cell> = HashSet<Cell>()
        val pending = ArrayDeque<Cell>()
        visited.add(start)
        pending.add(start)
        while (!pending.isEmpty()) {
            val cell = pending.removeFirst()
            cells.add(cell)
            for (neighbor in cell.neighbors()) {
                if (visited.add(neighbor) && openForFloorFill(neighbor)) pending.addLast(neighbor)
            }
        }
        return cells
    }

    private fun openForFloorFill(cell: Cell?): Boolean {
        if (!contains(cell) || !map.terrainAt(cell!!.x, cell.y).walkable() || floorAt(cell) != null)
            return false
        val structure = buildingAt(cell)
        if (structure == null) return true
        val layout: BuildingType.Layout = layouts.get(structure.id)!!
        return !layout.walls.contains(cell) && cell != layout.door
    }

    private fun previewFloorTrace(cells: List<Cell>): Placement {
        for (cell in cells) {
            val ground = previewGround(BuildingType.WOOD_FLOOR, listOf(cell))
            if (!ground.valid()) return ground
            val access = previewFloor(cell)
            if (!access.valid()) return access
        }
        return Placement(null, "")
    }

    private fun previewFloor(cell: Cell): Placement {
        val structure = buildingAt(cell)
        if (economy.hasPlot(cell) && structure == null) return Placement(cell, "Hay un cultivo")
        if (!anyoneCanReach(BuildingType.WOOD_FLOOR.layout(cell, 0).workStands))
            return Placement(
                cell,
                "No hay acceso al piso",
            )
        return Placement(null, "")
    }

    private fun previewWallTrace(cells: List<Cell>): Placement {
        val ground = previewGround(BuildingType.WALL, cells)
        if (!ground.valid()) return ground
        val access = wallAccess(cells)
        if (access.valid()) return access
        for (length in 1..cells.size) {
            val prefix = wallAccess(cells.subList(0, length))
            if (!prefix.valid()) return Placement(cells.get(length - 1), prefix.reason)
        }
        return access
    }

    private fun wallAccess(cells: List<Cell>): Placement {
        val entries = cells.flatMap(Cell::neighbors).distinct()
        return previewAccess(cells, cells, entries, cells.first(), wallPieces = cells)
    }

    private fun contains(cell: Cell?): Boolean {
        return map.contains(cell!!.x, cell.y)
    }

    private fun previewGround(type: BuildingType, footprint: List<Cell>): Placement {
        for (cell in footprint) {
            if (!map.contains(cell.x, cell.y)) return Placement(cell, "Fuera del mapa")
            if (!map.terrainAt(cell.x, cell.y).walkable()) return Placement(cell, "Hay agua")
            val onLayer = if (type.isFloor) floorAt(cell) else buildingAt(cell)
            val otherLayer = if (type.isFloor) buildingAt(cell) else floorAt(cell)
            if (onLayer != null || hasActiveWork(otherLayer))
                return Placement(cell, "Hay otra obra o edificio")
        }
        return Placement(null, "")
    }

    private fun previewAccess(
        footprint: List<Cell>,
        newBlocked: List<Cell>,
        entries: List<Cell>,
        focus: Cell,
        approach: Cell? = null,
        doorSides: List<Cell> = emptyList(),
        wallPieces: List<Cell> = emptyList(),
    ): Placement {
        val plannedBlocked: MutableSet<Cell> = HashSet<Cell>(newBlocked)
        for (layout in layouts.values) plannedBlocked.addAll(layout.blocked)
        val clearedGround: MutableSet<Cell> = HashSet<Cell>(footprint)
        if (approach != null) clearedGround.add(approach)
        for (site in buildings.values) {
            if (site.complete) continue
            val layout: BuildingType.Layout = layouts.get(site.id)!!
            clearedGround.addAll(layout.footprint)
            if (layout.approach != null) clearedGround.add(layout.approach)
        }
        val openAfterClearing = { cell: Cell ->
            map.contains(cell.x, cell.y) &&
                map.terrainAt(cell.x, cell.y).walkable() &&
                !blocked.contains(cell) &&
                (clearedGround.contains(cell) || (!economy.hasTree(cell) && !economy.hasRock(cell)))
        }
        val open = { cell: Cell -> openAfterClearing(cell) && !plannedBlocked.contains(cell) }
        val openEntries = entries.filter(open)
        if (openEntries.isEmpty()) return Placement(focus, "Entrada inaccesible")

        // A resident on a cell that stays passable determines which component to search.
        val resident = people.values.firstOrNull { open(it.position) }
        val starts = if (resident == null) openEntries else listOf(resident.position)
        val costs = Routes.Costs(width, height) { cell -> if (open(cell)) 1 else -1 }
        val explored = mutableListOf<Routes>()
        var firstFailure: Placement? = null
        for (start in starts) {
            if (explored.any { it.distance(start) >= 0 }) continue
            val future = Routes(costs, start)
            val entry = openEntries.firstOrNull { future.distance(it) >= 0 } ?: break
            val check = checkFutureAccess(
                future,
                entry,
                focus,
                plannedBlocked,
                openAfterClearing,
                doorSides,
                wallPieces,
            )
            if (check.valid()) return check
            if (firstFailure == null) firstFailure = check
            explored.add(future)
        }
        return firstFailure ?: Placement(focus, "Entrada inaccesible")
    }

    private fun checkFutureAccess(
        future: Routes,
        entry: Cell,
        focus: Cell,
        plannedBlocked: Set<Cell>,
        openAfterClearing: (Cell) -> Boolean,
        doorSides: List<Cell>,
        wallPieces: List<Cell>,
    ): Placement {
        for (side in doorSides) {
            if (future.distance(side) < 0)
                return Placement(side, "Dejá paso a ambos lados de la puerta")
        }
        for (wall in wallPieces) {
            if (wall.neighbors().none { cell: Cell -> future.distance(cell) >= 0 })
                return Placement(wall, "Dejá paso junto a cada pieza")
        }
        var beforeWalls: Routes? = null
        for (person in people.values) {
            var canReach = future.distance(person.position) >= 0
            if (!canReach && plannedBlocked.contains(person.position)) {
                if (isBedFoot(person.position)) {
                    canReach =
                        person.position.neighbors().any { cell: Cell -> future.distance(cell) >= 0 }
                } else if (!blocked.contains(person.position)) {
                    if (beforeWalls == null)
                        beforeWalls = Routes.unweighted(width, height, entry, openAfterClearing)
                    canReach = beforeWalls.distance(person.position) >= 0
                }
            }
            if (!canReach) return Placement(focus, "Entrada inaccesible")
        }
        for (site in buildings.values) {
            if (site.complete && site.type.isFloor) continue
            if (site.complete && site.type == BuildingType.WALL && !site.needsRepair() && !isDismantling(site))
                continue
            val layout: BuildingType.Layout = layouts.get(site.id)!!
            if (entrances(layout).none { cell: Cell -> future.distance(cell) >= 0 })
                return Placement(layout.approach ?: layout.footprint.first(), "Bloquea otra entrada")
        }
        return Placement(null, "")
    }

    fun place(type: BuildingType, origin: Cell, rotation: Int): Long {
        val check = preview(type, origin, rotation)
        require(check.valid()) { check.reason }
        val id = reserveIds(1)
        addPlan(id, type, origin, rotation)
        reprioritizeDeliveries(type, layouts.get(id)!!.footprint)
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
        val site = Building(id, type, origin, rotation, false, 0, 0, ColonySnapshot.FULL_CONDITION)
        addBuilding(site)
    }

    private fun reprioritizeDeliveries(type: BuildingType, footprint: List<Cell>) {
        // Cargo stays with its carrier when a new construction takes priority over storage.
        cancelJobs({ job: Job ->
            job.transfers() &&
                job.buildingId == 0L &&
                (job.resource == type.material ||
                    (!type.isFloor && footprint.contains(job.destination)))
        })
    }

    fun cancel(id: Long): Boolean {
        val site = buildings.get(id)
        if (site == null || site.complete) return false
        val layout: BuildingType.Layout = layouts.get(id)!!
        removeBuilding(site)
        cancelJobs({ job: Job -> job.buildingId == id })
        if (site.delivered > 0) {
            val anchor = if (layout.door == null) site.origin else layout.door
            val pending = PendingReturn(anchor, site.material(), site.delivered, site.importedWood)
            if (!tryReturn(pending)) pendingReturns.add(pending)
        }
        return true
    }

    private fun removeBuilding(site: Building) {
        val id = site.id
        val layout: BuildingType.Layout = layouts.remove(id)!!
        buildings.remove(id)
        layout.footprint.forEach({ o: Cell -> occupancy(site.type).remove(o) })
        doors.remove(id)
        dismantling.remove(id)
        if (tradePact?.postId == id) tradePact = null
        if (site.complete) {
            blocked.removeAll(layout.blocked)
            if (site.type == BuildingType.COOP) {
                economy.removeCoop(layout.inside.first())
                flock.loseHome(id)
            }
            if (!layout.walls.isEmpty() || layout.door != null) rooms = null
            if (!site.type.isFloor) navigationChanged()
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
                    !hasActiveWork(floorAt(anchor)) &&
                    economy.isReturnGround(
                        anchor,
                        pending.material,
                    ) &&
                    economy.deliver(anchor, pending.material, pending.units, 0, pending.importedWood)
            )
                return true
            val drops = planReturns(start, mutableListOf<Cell>(), products, pending.importedWood)
            if (drops != null) {
                economy.depositReturns(drops)
                return true
            }
            attempted.add(routesFrom(start))
        }
        return false
    }

    private fun planReturns(
        start: Cell,
        excluded: List<Cell>,
        products: Map<Resource, Int>,
        importedWood: Int,
    ): Map<Cell, ItemStack>? {
        val access = routesFrom(start)
        val candidates: MutableList<Cell> = ArrayList<Cell>()
        for (y in 0..<height) {
            for (x in 0..<width) {
                val cell = Cell(x, y)
                val floor = floorAt(cell)
                if (
                    access.distance(cell) >= 0 &&
                        !excluded.contains(cell) &&
                        buildingAt(cell) == null &&
                        !hasActiveWork(floor)
                )
                    candidates.add(cell)
            }
        }
        candidates.sortBy(access::distance)
        return economy.planReturns(candidates, products, importedWood)
    }

    private fun isDismantling(site: Building): Boolean {
        return dismantling.containsKey(site.id)
    }

    private fun hasActiveWork(site: Building?): Boolean {
        return site != null &&
            (!site.complete ||
                isDismantling(site) ||
                site.delivered > 0 ||
                people.values.any { person: Colonist ->
                    val job = person.job
                    job.buildingId == site.id && (job.transfers() || job.action == Action.WORK)
                })
    }

    private fun hasOtherLayerWork(site: Building): Boolean {
        return layouts
            .get(site.id)!!
            .footprint
            .map { cell -> if (site.type.isFloor) buildingAt(cell) else floorAt(cell) }
            .any { candidate -> hasActiveWork(candidate) }
    }

    fun designateDismantling(id: Long): Boolean {
        val site = buildings.get(id)
        if (site == null || !site.complete || isDismantling(site) || hasOtherLayerWork(site))
            return false
        val pact = tradePact
        if (pact?.postId == id && !pact.received) return false
        dismantling.put(id, 0)
        val layout: BuildingType.Layout = layouts.get(id)!!
        val nest: Cell? = if (site.type == BuildingType.COOP) layout.inside.first() else null
        cancelJobs({ job: Job ->
            job.buildingId == id ||
                (job.action == Action.HARVEST && job.destination == nest) ||
                (site.type == BuildingType.DEPOT &&
                    job.transfers() &&
                    job.buildingId == 0L &&
                    layout.inside.contains(job.destination)) ||
                (site.type == BuildingType.DEPOT && pact != null && job.action == Action.PICK_UP &&
                    job.isTradeTransfer(pact.postId) && job.source in layout.inside)
        })
        return true
    }

    fun cancelDismantling(id: Long): Boolean {
        if (dismantling.remove(id) == null) return false
        cancelJobs({ job: Job -> job.action == Action.DISMANTLE && job.buildingId == id })
        return true
    }

    fun setDoorOpen(id: Long, open: Boolean): Boolean {
        val current = doors.get(id)
        if (current == null) return false
        val door = checkNotNull(layouts.getValue(id).door)
        val next =
            if (open) DoorState.HELD_OPEN
            else if (doorOccupied(door)) DoorState.CLOSING else DoorState.CLOSED
        if (next == current) return false
        doors.put(id, next)
        if (next.open() != current.open()) doorPassageChanged(door, next.open(), null)
        return true
    }

    private fun occupied(cell: Cell?): Boolean {
        return people.values.any { person: Colonist -> person.position == cell }
    }

    private fun doorOccupied(cell: Cell?): Boolean =
        occupied(cell) || flock.anyAt { it == cell }

    private fun doorwayAt(cell: Cell): Building? {
        val site = buildingAt(cell)
        return if (
            site != null && doors.containsKey(site.id) && cell == layouts.get(site.id)!!.door
        )
            site
        else null
    }

    private fun move(person: Colonist, navigator: Navigator): Colonist {
        val next = checkNotNull(navigator.nextStep())
        val doorway = doorwayAt(next)
        if (doorway != null) doorsUsedThisTick.add(doorway.id)
        if (doorway != null && doors.get(doorway.id) == DoorState.CLOSED) {
            doors.put(doorway.id, DoorState.AUTO_OPEN)
            // Opening the first door on the chosen path can only improve that path for its opener.
            doorPassageChanged(next, true, navigator)
            return person
        }
        val terrain = map.terrainAt(next.x, next.y)
        val arrived = navigator.walk(terrain.movementTicks()) ?: return person
        if (terrain.canWear() && !economy.hasPlot(arrived) && !economy.hasBush(arrived) &&
            buildingAt(arrived)?.complete != true && floorAt(arrived)?.complete != true
        ) {
            map.recordFootstep(arrived)
        }
        return person.move(arrived)
    }

    fun siteNeedsClearing(id: Long): Boolean {
        val site = buildings.get(id)
        if (site == null || site.complete) return false
        val layout: BuildingType.Layout = layouts.get(id)!!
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
        val site = buildings.get(id)
        if (site == null) return ""
        val layout: BuildingType.Layout = layouts.get(id)!!
        if (isDismantling(site)) {
            val stands = dismantlingStands(layout)
            if (!anyoneCanReach(stands)) return "No hay acceso para desmontar"
            if (dismantling.get(id)!! < site.type.dismantleWork()) return ""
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
        if (hasOtherLayerWork(site)) return "Hay otra obra activa en la misma casilla"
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
        return movementTicks(cell, false) >= 0
    }

    private fun routePassable(cell: Cell?): Boolean {
        return movementTicks(cell, true) >= 0
    }

    private fun movementTicks(cell: Cell?, canOpenDoors: Boolean): Int {
        if (
            !contains(cell) ||
                blocked.contains(cell) ||
                economy.hasTree(cell) ||
                economy.hasRock(cell)
        )
            return -1
        val terrainTicks = map.terrainAt(cell!!.x, cell.y).movementTicks()
        if (terrainTicks < 0) return -1
        val doorway = doorwayAt(cell)
        if (doorway == null || doors.get(doorway.id)!!.open()) return terrainTicks
        return if (canOpenDoors) terrainTicks + 1 else -1
    }

    fun navigationChanged() {
        routes.clear()
        routeCosts = null
        navigators.values.forEach({ obj: Navigator -> obj.invalidate() })
        flock.accessChanged()
    }

    internal fun trailMarksChanged() {
        navigators.values.forEach(Navigator::invalidateSearch)
    }

    private fun doorPassageChanged(door: Cell, opened: Boolean, opener: Navigator?) {
        routes.clear()
        routeCosts = null
        flock.accessChanged()
        for (navigator in navigators.values) {
            if (navigator != opener) navigator.doorChanged(door, opened)
        }
    }

    private fun routesFrom(cell: Cell): Routes {
        routes[cell]?.let { return it }
        val costs = routeCosts ?: Routes.Costs(width, height) { movementTicks(it, true) }
            .also { routeCosts = it }
        if (routes.size >= ROUTE_CACHE_SIZE) routes.pollFirstEntry()
        return Routes(costs, cell, allowBlockedStart = isBedFoot(cell)).also { routes[cell] = it }
    }

    private fun anyoneCanReach(cells: List<Cell>): Boolean {
        return people.values.any { person: Colonist ->
            cells.any { cell: Cell -> routesFrom(person.position).distance(cell) >= 0 }
        }
    }

    private fun isBedFoot(cell: Cell?): Boolean {
        val site = buildingAt(cell)
        return site != null &&
            site.complete &&
            site.type == BuildingType.BED &&
            layouts.get(site.id)!!.footprint.first() == cell
    }

    fun roomSize(cell: Cell?): Int {
        if (rooms == null) {
            rooms =
                Rooms(
                    width,
                    height,
                    buildings.values.filter(Building::complete).map { layouts.getValue(it.id) },
                )
        }
        return rooms!!.sizeAt(cell)
    }

    fun assignBedOwner(bedId: Long, ownerId: Long): Boolean {
        val bed = buildings.get(bedId)
        if (
            bed == null ||
                bed.type != BuildingType.BED ||
                !bed.complete ||
                isDismantling(bed) ||
                bed.ownerId == ownerId
        )
            return false
        require(!(ownerId != 0L && !people.containsKey(ownerId))) { "Colono desconocido" }
        buildings.put(bedId, bed.withOwner(ownerId))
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
        flock.finishDay(day)
        economy.finishDay(
            day,
            { cell: Cell -> this.fertile(cell) },
            { cell: Cell ->
                cancelJobs({ job: Job -> job.action == Action.HARVEST && cell == job.destination })
            },
        )
    }

    fun tick(tick: Long) {
        doorsUsedThisTick.clear()
        henDangers.clear()
        pendingReturns.removeIf { pending: PendingReturn -> this.tryReturn(pending) }
        wearOccupiedBuildings()
        people.replaceAll { id: Long, person: Colonist ->
            observeFood(person.updateNeeds(tick, seed), tick)
        }
        for (person in people.values) seekFood(person, tick)
        people.replaceAll { id: Long, person: Colonist ->
            updateJob(person, stepAside(seekRest(person, tick)))
        }
        for (role in Role.PROFESSIONS) claimWork(role, tick)
        claimWork(Role.FREE, tick)
        for (person in people.values) seekForage(person)
        people.replaceAll { id: Long, person: Colonist -> updateJob(person, execute(person, tick)) }
        advanceTrade(tick)
        if (!flock.isEmpty()) {
            val closingFootprints = buildings.values
                .filter { !it.complete && it.progress + 1 == it.workNeeded() && it.suppliedWork() == it.workNeeded() }
                .map(::henClosingCells)
                .filter { it.isNotEmpty() }
            flock.tick(tick, WorldCalendar.at(tick, seed).isDaylight, henDangers, closingFootprints) { cell ->
                doorwayAt(cell)?.let { doorsUsedThisTick.add(it.id) }
            }
        }
        doors.replaceAll { id: Long, state: DoorState ->
            if (
                (state != DoorState.AUTO_OPEN && state != DoorState.CLOSING) ||
                    doorsUsedThisTick.contains(id) ||
                    doorOccupied(layouts.get(id)!!.door)
            )
                return@replaceAll state
            doorPassageChanged(checkNotNull(layouts.getValue(id).door), false, null)
            DoorState.CLOSED
        }
        converse(tick)
    }

    private fun henClosingCells(site: Building): List<Cell> {
        val layout = layouts.getValue(site.id)
        return if (site.type.hasRoof()) layout.footprint else layout.blocked + listOfNotNull(layout.door)
    }

    private fun converse(tick: Long) {
        val previous = lastConversation
        if (previous != null && tick - previous.tick < CONVERSATION_INTERVAL) return
        for (first in people.values) {
            if (!availableToTalk(first)) continue
            val second = people.tailMap(first.id, false).values.firstOrNull {
                availableToTalk(it) && withinTwoWalkableSteps(first.position, it.position)
            } ?: continue
            recordConversation(first, second, tick, previous)
            return
        }
    }

    private fun recordConversation(first: Colonist, second: Colonist, tick: Long, previous: Conversation?) {
        val forward = Direction(first.id, second.id)
        val reverse = Direction(second.id, first.id)
        val firstTrust = relationships[forward] ?: Relationship.NEUTRAL
        val secondTrust = relationships[reverse] ?: Relationship.NEUTRAL
        val lastTieStarter = previous?.lastTieStarterId
        val tied = firstTrust.trust == secondTrust.trust
        val firstStarts = when {
            tied -> lastTieStarter != first.id
            else -> firstTrust.trust > secondTrust.trust
        }

        val topic =
            if (previous?.topic == Conversation.Topic.SHARING) Conversation.Topic.DUTY
            else Conversation.Topic.SHARING
        val firstIdeal = topic.ideal(first, seed)
        val secondIdeal = topic.ideal(second, seed)
        val firstFavors = firstIdeal >= 2
        val secondFavors = secondIdeal >= 2
        if (firstFavors == secondFavors) {
            relationships[forward] = firstTrust.adjust(1)
            relationships[reverse] = secondTrust.adjust(1)
        } else if (firstIdeal - secondIdeal >= 2) {
            relationships[forward] = firstTrust.adjust(-1)
        } else if (secondIdeal - firstIdeal >= 2) {
            relationships[reverse] = secondTrust.adjust(-1)
        }
        val initiatorId = if (firstStarts) first.id else second.id
        val conversation = Conversation(
            tick,
            topic,
            initiatorId,
            if (firstStarts) second.id else first.id,
            if (firstStarts) firstFavors else secondFavors,
            if (firstStarts) secondFavors else firstFavors,
            if (tied) initiatorId else lastTieStarter,
        )
        lastConversation = conversation
        val firstChange = (relationships[forward] ?: Relationship.NEUTRAL).trust - firstTrust.trust
        val secondChange = (relationships[reverse] ?: Relationship.NEUTRAL).trust - secondTrust.trust
        recordChronicle(
            ChronicleEntry.Talk(
                tick,
                conversation.initiatorId,
                conversation.listenerId,
                topic,
                agreed = firstFavors == secondFavors,
                actorTrustChange = if (firstStarts) firstChange else secondChange,
                otherTrustChange = if (firstStarts) secondChange else firstChange,
            )
        )
    }

    private fun availableToTalk(person: Colonist): Boolean {
        val job = person.job
        return job.action == Action.IDLE ||
            (job.action == Action.SHELTER && job.destination == person.position)
    }

    private fun withinTwoWalkableSteps(from: Cell, to: Cell): Boolean {
        val distance = from.distanceTo(to)
        if (distance > 2 || !walkable(from) || !walkable(to)) return false
        return distance < 2 || from.neighbors().any { it.distanceTo(to) == 1 && walkable(it) }
    }

    private fun recordFoodGesture(fromId: Long, toId: Long, tick: Long, kind: FoodGesture.Kind) {
        val direction = Direction(fromId, toId)
        val previous = relationships[direction] ?: Relationship.NEUTRAL
        val updated = previous.adjust(kind.trustChange, FoodGesture(tick, kind))
        relationships[direction] = updated
        recordChronicle(ChronicleEntry.Food(tick, toId, fromId, kind, updated.trust - previous.trust))
    }

    private fun recordChronicle(entry: ChronicleEntry) {
        if (chronicle.size == ColonySnapshot.CHRONICLE_LIMIT) chronicle.removeFirst()
        chronicle.addLast(entry)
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
            if (person.role != role || (current != Action.IDLE && current != Action.SHELTER))
                continue
            val next = chooseWork(person, tick)
            if (next !== person) people.put(person.id, updateJob(person, next))
        }
    }

    private fun seekForage(person: Colonist) {
        val job = person.job
        val foraging = job.reason == JobReason.FOOD_SHORTAGE
        val hungry = person.hunger >= ColonySnapshot.HUNGER_CRITICAL
        if (person.cargo > 0 || job.action.interruptsWork() || job.action == Action.MOVE) return
        if (!foraging && job.action == Action.HARVEST) return
        if (!foraging && !hungry && job.action != Action.IDLE && job.action != Action.SHELTER) return

        val access = routesFrom(person.position)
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
            included = { cell -> !dismantlingAt(cell) },
            includeUnmarkedBushes = true,
        ) ?: return
        people[person.id] = updateJob(person, person.assign(harvest.withReason(JobReason.FOOD_SHORTAGE)))
    }

    private fun seekFood(person: Colonist, tick: Long) {
        var person = person
        if (!needsMeal(person)) return
        val access = routesFrom(person.position)
        val meal = economy.meal(person, access::distance)
        if (meal == null) {
            reactToFoodShortage(person, tick, access)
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
                relationships[Direction(person.id, other.id)]?.trust ?: 0,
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
        val access = routesFrom(person.position)
        var closest: Cell? = null
        var travelTicks = Int.MAX_VALUE
        for (observation in person.mind.food) {
            val cell = observation.cell
            val distance = access.distance(cell)
            if (
                distance < 0 ||
                    distance > MAX_EMERGENCY_TRAVEL ||
                    person.hunger + distance >= RationDecision.KEEP_HUNGER ||
                    !canHarvestInEmergency(
                        person,
                        cell,
                    )
            )
                continue
            if (
                distance < travelTicks ||
                    (distance == travelTicks && (closest == null || cell < closest))
            ) {
                closest = cell
                travelTicks = distance
            }
        }
        if (closest == null)
            return FoodAlternative(
                if (person.mind.food.isEmpty()) "Sin una fuente conocida"
                else
                    "Fuentes conocidas agotadas, reservadas, sin espacio o fuera de alcance (hasta 20 ticks)"
            )
        return FoodAlternative(closest, travelTicks, "")
    }

    private fun canHarvestInEmergency(person: Colonist, cell: Cell): Boolean {
        return !dismantlingAt(cell) && economy.canHarvest(person, cell, false, true)
    }

    private fun rationRival(person: Colonist, meal: Cell, access: Routes): Colonist? {
        if (hasFoodPickup(person) || hasPendingShare(person)) return null
        for (other in people.tailMap(person.id, false).values) {
            if (
                needsMeal(other) &&
                    !hasFoodPickup(other) &&
                    !hasPendingShare(other) &&
                    !hasEmergencyHarvest(other) &&
                    economy.isOnlyFreeRation(
                        meal,
                        access::distance,
                    ) &&
                    economy.isOnlyFreeRation(
                        meal,
                        { cell: Cell -> routesFrom(other.position).distance(cell) },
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
        if (person.inBed() && canRestAt(person, buildings.get(person.job.buildingId))) {
            if (!person.mind.duty.resting) {
                val paused = person.pausedJob
                val leftWork =
                    person.mind.duty.matches(paused) &&
                        canReserveAgain(person, paused) &&
                        reachable(paused, routesFrom(person.position))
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
                reachable(current, routesFrom(person.position))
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
        val access = routesFrom(person.position)
        var best: Job? = null
        var nearest = Int.MAX_VALUE
        var preferred = false
        for (site in buildings.values) {
            if (!canRestAt(person, site)) continue
            val layout: BuildingType.Layout = layouts.get(site.id)!!
            val owned = site.ownerId == person.id
            if (!owned && preferred) continue
            val bed =
                if (site.type == BuildingType.BED) layout.footprint.first()
                else
                    availableStand(
                        person,
                        access,
                        layout.inside.filter { cell: Cell -> !dismantlingAt(cell) }.toList(),
                    )
            if (bed == null || economy.reservedStand(person, bed)) continue
            var distance = access.distance(bed)
            if (distance < 0 && site.type == BuildingType.BED) {
                val entrance: Cell? = restEntrance(access, layout)
                if (entrance != null)
                    distance =
                        access.distance(entrance) + map.terrainAt(bed.x, bed.y).movementTicks()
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
        if (site == null || !site.complete || isDismantling(site)) return false
        if (site.type == BuildingType.CABIN) return true
        if (site.type != BuildingType.BED || (site.ownerId != 0L && site.ownerId != person.id))
            return false
        val foot: Cell = layouts.get(site.id)!!.footprint.first()
        return map.terrainAt(foot.x, foot.y).walkable() &&
            !dismantlingAt(foot) &&
            roomSize(foot) > 0
    }

    private fun stepAside(person: Colonist): Colonist {
        if (
            dismantlingAt(person.position) &&
                person.job.action != Action.MOVE &&
                person.job.action != Action.EAT
        ) {
            var site = buildingAt(person.position)
            if (site == null || !isDismantling(site)) site = floorAt(person.position)
            val layout: BuildingType.Layout = layouts.get(site!!.id)!!
            val exit =
                availableStand(person, routesFrom(person.position), dismantlingStands(layout))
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
        val layout: BuildingType.Layout = layouts.get(site.id)!!
        if (!mustVacate(layout, person.position)) return person
        val exit = constructionExit(person, layout, routesFrom(person.position))
        return if (exit == null) person else person.assign(Job(Action.MOVE, 0, null, exit, 0))
    }

    private fun wearOccupiedBuildings() {
        for (site in buildings.values) {
            if (!site.complete || site.condition == 0 || site.type.isFloor) continue
            var uses = 0
            for (person in people.values) {
                if (layouts.get(site.id)!!.footprint.contains(person.position)) uses++
            }
            if (uses > 0) buildings.put(site.id, site.wear(uses))
        }
    }

    private fun chooseWork(person: Colonist, tick: Long): Colonist {
        val access = routesFrom(person.position)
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
        val reaction = tradePolitics.activeReaction(person.id, tick)?.kind
        val candidates: ArrayList<WorkChoice> = ArrayList<WorkChoice>()
        var ownScore: Int? = null
        fun consider(job: Job, profession: Role) {
            val choice = workChoice(
                person, access, interests, profession, job, lacksMeal, returns,
                if (profession == own) duty else 0,
                reactionWeight(reaction, job),
            )
            candidates.add(choice)
            if (profession == own) {
                val score = choice.score()
                ownScore = max(ownScore ?: score, score)
            }
        }
        for (profession in Role.PROFESSIONS) {
            val job = availableWork(person, profession, access, reaction)
            if (job != null) consider(job, profession)
            if (profession == Role.HAUL && reaction == TradePolitics.Reaction.Kind.ANGER) {
                val shipment = tradeJob(person, access)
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
                        { cell: Cell -> harvestProfession(cell) == profession },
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
                candidate.reactionPoints < 0 -> " − enojo por el trueque ${-candidate.reactionPoints}"
                candidate.reactionPoints > 0 ->
                    " + ${checkNotNull(reaction).label.lowercase()} por el trueque ${candidate.reactionPoints}"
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
                    " · " +
                    candidate.experience +
                    " XP · ruta " +
                    candidate.distance +
                    (if (eligible) "" else " · no supera el umbral para cambiar de oficio"))
            )
            if (!eligible) continue
            if (best == null || WorkChoice.ORDER.compare(candidate, best) < 0) best = candidate
        }
        if (best == null) {
            val idle = idleJob(person)
            return if (idle == person.job) person else person.assign(idle)
        }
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

    private fun availableWork(
        person: Colonist,
        profession: Role,
        access: Routes,
        reaction: TradePolitics.Reaction.Kind? = null,
    ): Job? {
        if (person.cargo > 0 && profession != Role.HAUL && profession != Role.BUILD) return null
        var best =
            when (profession) {
                Role.GATHER ->
                    preferWork(
                        economy.harvestJob(
                            person,
                            access::distance,
                            { cell: Cell -> harvestProfession(cell) == profession },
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
                        { cell: Cell -> harvestProfession(cell) == profession },
                    )

                Role.LUMBER ->
                    economy.chopJob(
                        person,
                        access::distance,
                        0,
                    )

                Role.HAUL -> {
                    val shipment = if (reaction == TradePolitics.Reaction.Kind.ANGER) null else tradeJob(person, access)
                    shipment ?: economy.storageJob(person, access::distance)
                }

                Role.BUILD,
                Role.FREE -> null
            }
        var siteWork: Job? = null
        var repairWork: Job? = null
        for (site in buildings.values) {
            if (isDismantling(site)) {
                if (profession == Role.BUILD && person.cargo == 0)
                    siteWork = preferWork(siteWork, dismantleJob(person, access, site), access, reaction)
                continue
            }
            if (site.complete && (!site.needsRepair() || hasOtherLayerWork(site))) continue
            var candidate: Job? = null
            if (!site.complete && person.cargo == 0 && profession != Role.BUILD) {
                candidate = clearanceJob(person, access, site, profession)
            }
            if (profession == Role.HAUL || profession == Role.BUILD) {
                candidate = preferWork(candidate, siteJob(person, access, site, profession), access, reaction)
            }
            if (site.complete) repairWork = preferWork(repairWork, candidate, access, reaction)
            else siteWork = preferWork(siteWork, candidate, access, reaction)
        }
        siteWork = preferWork(repairWork, siteWork, access, reaction)
        best = preferWork(siteWork, best, access, reaction)
        if (best == null && profession == Role.LUMBER) {
            val site = constructionNeedingWood(person, access)
            if (site != 0L) return economy.chopJob(person, access::distance, site)
        }
        return best
    }

    private fun preferWork(
        best: Job?,
        candidate: Job?,
        access: Routes,
        reaction: TradePolitics.Reaction.Kind?,
    ): Job? {
        if (reaction != null && best != null && candidate != null) {
            val currentWeight = reactionWeight(reaction, best)
            val candidateWeight = reactionWeight(reaction, candidate)
            if (candidateWeight != currentWeight) return if (candidateWeight > currentWeight) candidate else best
        }
        return closer(best, candidate, access)
    }

    private fun reactionWeight(reaction: TradePolitics.Reaction.Kind?, job: Job): Int = when (reaction) {
        TradePolitics.Reaction.Kind.ANGER -> when {
            job.action == Action.HARVEST && job.buildingId == 0L -> 4
            tradePact?.let { job.isTradeTransfer(it.postId) } == true -> -3
            else -> 0
        }
        TradePolitics.Reaction.Kind.JOY -> {
            val project = buildings[job.buildingId]
            when {
                project == null || project.complete -> 0
                job.action == Action.WORK -> 3
                job.transfers() && job.resource == Resource.WOOD -> 2
                else -> 0
            }
        }
        null -> 0
    }

    private fun harvestProfession(cell: Cell?): Role {
        return if (economy.hasPlot(cell)) Role.FARM else Role.GATHER
    }

    private fun idleJob(person: Colonist): Job {
        val access = routesFrom(person.position)
        val underfoot = buildingAt(person.position)
        if (
            underfoot != null &&
                !underfoot.complete &&
                layouts.get(underfoot.id)!!.blocked.contains(person.position)
        ) {
            val layout: BuildingType.Layout = layouts.get(underfoot.id)!!
            val exit =
                if (layout.door == null) constructionExit(person, layout, access) else layout.door
            if (exit != null) return Job(Action.MOVE, 0, null, exit, 0)
        }
        if (person.cargo > 0) {
            val drop = economy.putDownCargo(person, access::distance)
            return if (drop.action == Action.IDLE) drop else drop.withReason(JobReason.SECURE_CARGO)
        }
        for (site in buildings.values) {
            if (!site.complete || site.type != BuildingType.CABIN || isDismantling(site)) continue
            val stand =
                availableStand(
                    person,
                    access,
                    layouts
                        .get(site.id)!!
                        .inside
                        .filter { cell: Cell -> !dismantlingAt(cell) }
                        .toList(),
                )
            if (stand != null) return Job(Action.SHELTER, site.id, null, stand, 0)
        }
        return Job.IDLE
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
                    neighbor == null || !layouts.get(neighbor.id)!!.blocked.contains(cell)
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
        val layout: BuildingType.Layout = layouts.get(site.id)!!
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
                        harvestProfession(cell) == profession &&
                        access.distance(cell) >= 0 &&
                        economy.canHarvest(person, cell, true)
                ) {
                    best = closer(best, Job(Action.HARVEST, site.id, null, cell, 0), access)
                }
            }
        }
        return best
    }

    private fun siteJob(person: Colonist, access: Routes, site: Building, profession: Role): Job? {
        val stand = constructionStand(person, access, layouts.get(site.id)!!)
        if (stand == null) return null
        if (profession == Role.HAUL) {
            return economy.transferJob(
                person,
                access::distance,
                stand,
                site.id,
                site.material(),
                unreservedMaterialNeeded(person, site),
                3,
            )
        }
        val ready =
            site.progress < site.suppliedWork() &&
                (site.progress + 1 < site.workNeeded() || !siteNeedsClearing(site.id))
        return if (ready) Job(Action.WORK, site.id, null, stand, 0) else null
    }

    private fun unreservedMaterialNeeded(person: Colonist, site: Building): Int {
        var missing = site.cost() - site.delivered
        for (other in people.values) {
            if (other.id != person.id && other.job.buildingId == site.id) missing -= other.job.units
        }
        return missing
    }

    private fun constructionNeedingWood(person: Colonist, access: Routes): Long {
        var supply: Long = -1
        for (site in buildings.values) {
            val layout: BuildingType.Layout = layouts.get(site.id)!!
            if (
                site.complete ||
                    site.material() != Resource.WOOD ||
                    site.delivered == site.cost() ||
                    entrances(layout).none { cell: Cell -> access.distance(cell) >= 0 }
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
            val target = buildings.get(job.buildingId)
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

    private fun dismantlingAt(cell: Cell?): Boolean {
        val structure = buildingIds.get(cell)
        val floor = floorIds.get(cell)
        return (structure != null && dismantling.containsKey(structure)) ||
            (floor != null && dismantling.containsKey(floor))
    }

    private fun dismantlingStands(layout: BuildingType.Layout): List<Cell> {
        return layout.outsideStands().filter { cell: Cell -> !dismantlingAt(cell) }.toList()
    }

    private fun dismantleJob(person: Colonist, access: Routes, site: Building): Job? {
        val layout: BuildingType.Layout = layouts.get(site.id)!!
        val stand = availableStand(person, access, dismantlingStands(layout))
        if (stand == null) return null
        if (
            dismantling.get(site.id) == site.type.dismantleWork() &&
                (layout.footprint.any { cell: Cell -> this.occupied(cell) } ||
                    salvageDrops(
                        site,
                        stand,
                    ) == null)
        )
            return null
        return Job(Action.DISMANTLE, site.id, null, stand, 0)
    }

    private fun salvageDrops(site: Building, stand: Cell): Map<Cell, ItemStack>? {
        val layout: BuildingType.Layout = layouts.get(site.id)!!
        val products = EnumMap<Resource, Int>(Resource::class.java)
        products.put(site.type.material, site.type.salvageUnits())
        if (site.delivered > 0)
            products.merge(site.material(), site.delivered) { a: Int, b: Int ->
                Integer.sum(
                    a,
                    b,
                )
            }
        if (site.type == BuildingType.COOP)
            products.put(Resource.FOOD, checkNotNull(economy.plotAt(layout.inside.first())).units)
        return planReturns(stand, layout.footprint, products, site.importedWood)
    }

    private fun hasSalvageSpace(site: Building, stands: List<Cell>): Boolean {
        val checked: MutableList<Cell> = ArrayList<Cell>()
        for (person in people.values) {
            val access = routesFrom(person.position)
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
        val start = person.position
        val leavingBed = isBedFoot(start)
        val navigator: Navigator = navigators.get(person.id)!!
        var goal = job.nextGoal()
        if (job.action == Action.IDLE) {
            if (!leavingBed) return person
            goal = Companion.restEntrance(routesFrom(start), layouts.get(buildingAt(start)!!.id)!!)
            if (goal == null) {
                navigator.clear()
                return person
            }
        }
        val bed = if (job.action == Action.REST) buildings.get(job.buildingId) else null
        if (job.action == Action.REST && !canRestAt(person, bed)) return resumePausedJob(person)
        val enteringBed = bed != null && bed.type == BuildingType.BED
        if (job.action == Action.PICK_UP && !routePassable(job.destination))
            return failRoute(person)
        if (start != goal) {
            val destination = checkNotNull(goal)
            val result =
                navigator.find(start, destination) { cell ->
                    when {
                        enteringBed && cell == destination ->
                            map.terrainAt(cell.x, cell.y).movementTicks()
                        leavingBed && cell == start -> 1
                        else -> movementTicks(cell, canOpenDoors = true)
                    }
                }
            if (result == Navigator.Result.PENDING) return person
            if (result == Navigator.Result.UNREACHABLE) return failRoute(person)
        } else if (!enteringBed && !leavingBed && !routePassable(start)) {
            return failRoute(person)
        }
        if (
            job.action == Action.PICK_UP && routesFrom(job.sourceCell).distance(job.destination) < 0
        ) {
            return failRoute(person)
        }
        if (
            job.action == Action.CHOP &&
                job.buildingId != 0L &&
                !needsConstructionFelling(
                    person,
                    job,
                    routesFrom(start),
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
                        Economy.TREE_WOOD,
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
                        Rock.YIELD,
                    )
                    .learnFrom(job, seed, 1)
            }

            Action.HARVEST -> {
                val profession: Role = harvestProfession(job.destination)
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
                person.assign(Job.IDLE).gainExperience(profession, units).learnFrom(job, seed, 1)
            }

            Action.PICK_UP -> {
                val importedWood = economy.removeUnits(job.sourceCell, job.units)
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
                    importedWood,
                )
            }

            Action.DELIVER -> {
                val pact = tradePact
                val importedWood = min(person.importedWood, job.units)
                if (pact != null && job.isTradeTransfer(pact.postId)) {
                    tradePact = pact.stage(job.units)
                } else if (job.buildingId == 0L) {
                    if (
                        !economy.deliver(
                            job.destinationCell,
                            job.reservedResource,
                            job.units,
                            person.id,
                            importedWood,
                        )
                    )
                        return person.assign(Job.IDLE)
                } else {
                    buildings.compute(job.buildingId) { _, site ->
                        checkNotNull(site).receive(job.units, importedWood)
                    }
                }
                person
                    .carry(job.resource, person.cargo - job.units, Job.IDLE, person.importedWood - importedWood)
                    .gainExperience(Role.HAUL, job.units)
                    .learnFrom(job, seed, 1)
            }

            Action.EAT -> {
                economy.removeUnits(job.destinationCell, job.units)
                resumePausedJob(resolveSharing(person, true, tick).finishMeal())
            }

            Action.WORK -> work(person, tick)
            Action.DISMANTLE -> dismantle(person)
            Action.MOVE,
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
        return person.assign(Job.IDLE).learnFrom(job, seed, -1)
    }

    private fun resolveSharing(eater: Colonist, ate: Boolean, tick: Long): Colonist {
        var eater = eater
        if (eater.mind.keptMealTick != 0L) {
            val own = checkNotNull(eater.scarcity.lastDecision)
            val other: Colonist = people.get(own.otherId)!!
            val otherHungrier = other.hunger > eater.hunger
            eater = eater.withMind(eater.mind.settleOwnRation(ate, otherHungrier, tick))
            if (
                ate && own.otherHungrier && other.hunger >= ColonySnapshot.HUNGER_CRITICAL &&
                    withinTwoWalkableSteps(other.position, eater.position)
            ) {
                recordFoodGesture(other.id, eater.id, tick, FoodGesture.Kind.WITNESSED_RATION_KEPT)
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
                recordFoodGesture(eater.id, giver.id, tick, FoodGesture.Kind.RECEIVED_RATION)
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
            val access = routesFrom(person.position)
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
        val site = buildings.get(job.buildingId)
        if (job.buildingId != 0L && site == null) return false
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
                    !isDismantling(site) &&
                    !hasOtherLayerWork(site) &&
                    site.progress < site.suppliedWork() &&
                    !economy.reservedStand(
                        person,
                        job.destinationCell,
                    )

            Action.DISMANTLE ->
                site != null &&
                    isDismantling(site) &&
                    dismantlingStands(layouts.get(site.id)!!).contains(job.destination) &&
                    !economy.reservedStand(person, job.destinationCell)

            Action.SHELTER ->
                site != null &&
                    site.complete &&
                    !isDismantling(site) &&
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

    private fun canContinueEmergencyHarvest(person: Colonist, job: Job): Boolean {
        if (job.reason == JobReason.EMERGENCY_HARVEST &&
            person.hunger !in ColonySnapshot.HUNGER_CRITICAL until RationDecision.KEEP_HUNGER
        ) return false
        return canHarvestInEmergency(person, job.destinationCell)
    }

    private fun hasDeliverySpace(person: Colonist, job: Job, site: Building?): Boolean {
        val pact = tradePact
        if (pact != null && job.isTradeTransfer(pact.postId)) {
            return pact.arrivalTick == null &&
                (job.source == null || (economy.isDepotStorage(job.source) &&
                    freeDepotRations(job.destinationCell) - pact.reserve >= job.units)) &&
                remainingTradeRations(pact, person.id) >= job.units
        }
        if (site == null)
            return economy.storageSpace(job.destinationCell, job.resource, person.id) >= job.units
        return (!site.complete || site.needsRepair()) &&
            !isDismantling(site) &&
            !hasOtherLayerWork(site) &&
            job.resource == site.material() &&
            unreservedMaterialNeeded(
                person,
                site,
            ) >= job.units &&
            !economy.reservedStand(person, job.destinationCell)
    }

    private fun needsConstructionFelling(person: Colonist, job: Job, access: Routes): Boolean {
        val site = buildings.get(job.buildingId)
        return site != null &&
            !site.complete &&
            (layouts.get(site.id)!!.needsClearingAt(job.source) ||
                constructionNeedingWood(person, access) != 0L)
    }

    private fun work(person: Colonist, tick: Long): Colonist {
        val site: Building = buildings.get(person.job.buildingId)!!
        if (site.progress >= site.suppliedWork()) return person.assign(Job.IDLE)
        if (!site.complete && site.progress + 1 == site.workNeeded()) {
            val layout: BuildingType.Layout = layouts.get(site.id)!!
            if (siteNeedsClearing(site.id)) return person.assign(Job.IDLE)
            if (people.values.any { p: Colonist -> mustVacate(layout, p.position) }) return person
            if (flock.anyAt(henClosingCells(site)::contains)) return person
            if (!site.type.isFloor)
                layout.footprint.forEach({ cell: Cell -> economy.removeStockpile(cell) })
            blocked.addAll(layout.blocked)
            if (!layout.walls.isEmpty() || layout.door != null) rooms = null
            if (!site.type.isFloor) navigationChanged()
        }
        val next = site.work()
        buildings.put(site.id, next)
        if (site.importedWood > 0 && next.importedWood == 0) {
            val reaction = TradePolitics.Reaction(tick, person.id, TradePolitics.Reaction.Kind.JOY, site.type)
            tradePolitics = tradePolitics.withReaction(reaction)
        }
        if (!site.complete && next.complete) {
            var removedMark = false
            for (cell in layouts.getValue(site.id).footprint) {
                if (map.clearWear(cell)) removedMark = true
            }
            if (removedMark) trailMarksChanged()
            cancelJobs({ job: Job ->
                (job.action == Action.CHOP ||
                    job.action == Action.HARVEST ||
                    job.action == Action.QUARRY) && job.buildingId == site.id
            })
            if (site.layout().door != null) doors.put(site.id, DoorState.CLOSED)
            if (site.type == BuildingType.COOP) {
                val layout = layouts.getValue(site.id)
                economy.addCoop(layout.inside.first())
                flock.house(site.id, layout, reserveIds)
            }
        }
        val experienced = person.gainExperience(Role.BUILD, 1)
        return if (next.progress >= next.suppliedWork())
            experienced.assign(Job.IDLE).learnFrom(person.job, seed, 1)
        else experienced
    }

    private fun dismantle(person: Colonist): Colonist {
        var person = person
        val work = person.job
        val site: Building = buildings.get(work.buildingId)!!
        var progress: Int = dismantling.get(site.id)!!
        if (progress < site.type.dismantleWork()) {
            if (!flock.isEmpty()) henDangers.add(
                Flock.Danger(HenSnapshot.Reason.DISMANTLING, layouts.getValue(site.id).footprint)
            )
            dismantling.put(site.id, ++progress)
            person = person.gainExperience(Role.BUILD, 1)
            if (progress < site.type.dismantleWork()) return person
        }
        if (layouts.get(site.id)!!.footprint.any { cell: Cell -> this.occupied(cell) })
            return person.assign(Job.IDLE)
        val drops = salvageDrops(site, person.position)
        if (drops == null) return person.assign(Job.IDLE)
        cancelJobs({ job: Job -> job.buildingId == site.id })
        economy.depositReturns(drops)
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
        val site = buildings.get(job.buildingId)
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
                Action.DISMANTLE -> "Desmontando " + target
                Action.MOVE -> "Despejando la obra"
                Action.SHELTER ->
                    if (person.position == job.destination) "En la cabaña · " + waiting(person)
                    else "Volviendo a la cabaña"

                Action.IDLE -> waiting(person)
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
                    if (harvestProfession(job.destination) == Role.FARM) "cosechar"
                    else "recolectar"
                Action.QUARRY -> "extraer piedra"
                Action.PICK_UP,
                Action.DELIVER -> "transportar"
                Action.WORK ->
                    if (buildings.get(job.buildingId)!!.complete) "reparar" else "construir"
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
        }
    }

    private fun waiting(person: Colonist): String {
        for (site in buildings.values) {
            if (
                !isDismantling(site) &&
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
        private const val CONVERSATION_INTERVAL = 120
        private const val ROUTE_CACHE_SIZE = 64
        private const val MAX_EMERGENCY_TRAVEL = 20

        private fun hasChosenWork(person: Colonist): Boolean {
            return person.job.reason.chosenWork() || person.pausedJob.reason.chosenWork()
        }

        private fun doorSides(door: Cell, rotation: Int): List<Cell> {
            val dx = rotation % 2
            val dy = 1 - dx
            return listOf(door.plus(dx, dy), door.plus(-dx, -dy))
        }

        private fun areaCells(from: Cell, to: Cell): MutableList<Cell> {
            val cells: MutableList<Cell> = ArrayList<Cell>()
            val area = RoomPlan(from, to)
            for (y in area.min.y..area.max.y) {
                for (x in area.min.x..area.max.x) cells.add(Cell(x, y))
            }
            return cells
        }

        private fun entrances(layout: BuildingType.Layout): List<Cell> {
            if (layout.approach != null) return listOf(layout.approach)
            if (layout.door != null) return listOf(layout.door)
            if (layout.footprint.size > 1) return bedEntrances(layout)
            return layout.workStands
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

        private fun bedEntrances(layout: BuildingType.Layout): List<Cell> {
            return layout.footprint
                .first()
                .neighbors()
                .filter { cell: Cell -> !layout.footprint.contains(cell) }
                .toList()
        }

        private fun restEntrance(access: Routes, layout: BuildingType.Layout): Cell? {
            return bedEntrances(layout)
                .filter { cell: Cell -> access.distance(cell) >= 0 }
                .minByOrNull(access::distance)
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
                person.experienceIn(profession),
                access.distance(job.nextGoal()),
            )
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
