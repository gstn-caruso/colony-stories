package com.colonystories.simulation.colony

import com.colonystories.simulation.animals.HenSnapshot
import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.army.Army
import com.colonystories.simulation.colony.population.Population
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.colony.social.ChronicleEntry
import com.colonystories.simulation.colony.social.Conversation
import com.colonystories.simulation.colony.social.Relationship
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.StockPriority
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeConflict.Tension
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.economy.trade.TradeRelations
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.navigation.NavigationSnapshot
import com.colonystories.simulation.navigation.NavigationSnapshot.Visit
import com.colonystories.simulation.world.StatefulRandom
import java.util.Collections
import java.util.EnumMap
import java.util.HashMap
import java.util.HashSet
import java.util.List.copyOf as immutableList
import java.util.Map.copyOf as immutableMap
import java.util.TreeMap
import kotlin.math.max
import kotlin.math.min

/** Captura los habitantes, las obras y la economía. Valida las referencias al restaurar la colonia. */
@ConsistentCopyVisibility
data class ColonySnapshot
private constructor(
    val trees: Map<Cell, Tree>,
    val bushes: Map<Cell, Bush>,
    val piles: Map<Cell, ItemStack>,
    val stockpiles: Map<Cell, Stockpile>,
    val buildings: List<Building>,
    val colonists: List<Colonist>,
    val foodPlots: Map<Cell, FoodPlot>,
    val professionSlots: Map<Role, Int>,
    val rocks: Map<Cell, Rock>,
    val doors: Map<Long, DoorState>,
    val dismantling: Map<Long, Int>,
    val pendingReturns: List<PendingReturn>,
    val navigation: Map<Long, NavigationSnapshot>,
    val relationships: Map<Relationship.Direction, Relationship>,
    val lastConversation: Conversation?,
    /** Oldest first, including the execution order within a tick. */
    val chronicle: List<ChronicleEntry>,
    val hens: List<HenSnapshot>,
    val forageConsumed: Map<Cell, Int>,
    val tradePact: TradePact?,
    val tradePolitics: TradePolitics,
    val stockPriorities: Map<Cell, StockPriority>,
    val tradeRelations: TradeRelations,
    val population: Population,
    val army: Army,
) {
    internal fun withFoundingDates(tick: Long, seed: Long): ColonySnapshot {
        if (colonists.all { it.id in population.histories && it.id in population.residents }) return this
        return copy(population = population.withFoundingDates(colonists.map { it.id }, WorldCalendar.date(tick), seed,
            chronicle.filterIsInstance<ChronicleEntry.Milestone>()))
    }

    fun residentName(id: Long): String? = population.deceased[id]?.name ?: colonists.firstOrNull { it.id == id }?.name

    internal fun withRocks(rocks: Map<Cell, Rock>): ColonySnapshot =
        copy(rocks = sortedSnapshot(rocks))

    fun stockPriority(cell: Cell): StockPriority = stockPriorities.getOrDefault(cell, StockPriority.NORMAL)

    private fun hasUnidentifiedSource(job: Job): Boolean {
        if (job.sourceStackId != 0L || job.resource == null) return false
        val pickup = job.reservation()?.pickup ?: return false
        return piles[pickup]?.resource == job.resource
    }

    internal fun identifyStacks(allocate: () -> Long): ColonySnapshot {
        val pact = tradePact
        val unassignedCargo = colonists.any { person ->
            (person.cargo > 0 && person.cargoId == 0L) ||
                hasUnidentifiedSource(person.job) || hasUnidentifiedSource(person.pausedJob)
        }
        if (!unassignedCargo && piles.values.none { it.id == 0L } &&
            buildings.none { it.delivered > 0 && it.materialId == 0L } &&
            pendingReturns.none { it.id == 0L } && (pact == null || !pact.needsStackIds())
        ) return this
        // Assign new stack IDs in a deterministic order.
        val ground = piles.mapValues { (_, pile) -> if (pile.id == 0L) pile.copy(id = allocate()) else pile }
        fun identifySource(job: Job): Job {
            val pickup = job.reservation()?.pickup ?: return job
            val id = ground[pickup]?.takeIf { it.resource == job.resource }?.id ?: return job
            return if (job.sourceStackId == 0L) job.withSourceStack(id) else job
        }
        val carriers = colonists.sortedBy { it.id }.associate { person ->
            person.id to person.identifyCargo(allocate).withJobs(identifySource(person.job), identifySource(person.pausedJob))
        }
        val sites = buildings.sortedBy { it.id }.associate { site ->
            site.id to if (site.delivered > 0 && site.materialId == 0L) site.copy(materialId = allocate()) else site
        }
        val returns = pendingReturns.map { if (it.id == 0L) it.copy(id = allocate()) else it }
        return copy(
            piles = sortedSnapshot(ground),
            colonists = immutableList(colonists.map { carriers.getValue(it.id) }),
            buildings = immutableList(buildings.map { sites.getValue(it.id) }),
            pendingReturns = immutableList(returns),
            tradePact = pact?.identifyStacks(allocate),
        )
    }

    fun relationship(fromId: Long, toId: Long): Relationship =
        relationships[Relationship.Direction(fromId, toId)] ?: Relationship.NEUTRAL

    fun occupiedSlots(role: Role): Int {
        return Companion.occupiedSlots(colonists, role)
    }

    fun slots(role: Role): Int {
        if (role.hasWorkplace) {
            return buildings.asSequence()
                .filter { it.complete && it.workplaceRole == role && it.id !in dismantling }
                .sumOf { it.workplaceSlots.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return (if (professionSlots.isEmpty()) occupiedSlots(role)
        else professionSlots.getOrDefault(role, 0))
    }

    fun unitsAt(cell: Cell?, resource: Resource?): Int {
        val pile = piles.get(cell!!)
        return if (pile != null && pile.resource == resource) pile.units else 0
    }

    /** Check cross-entity references once at the save/load boundary, outside the tick loop. */
    fun validate(map: MapSnapshot, nextId: Long, tick: Long, catalog: ContentCatalog = ContentCatalog.STANDARD) {
        val ids: MutableSet<Long> = HashSet<Long>()
        val occupied: MutableSet<Cell> = HashSet<Cell>()
        val floors: MutableSet<Cell> = HashSet<Cell>()
        val activeWorks: MutableSet<Cell> = HashSet<Cell>()
        val finishedFootprints: MutableSet<Cell> = HashSet<Cell>()
        val sites: MutableMap<Long, Building> = HashMap<Long, Building>()
        val coops: MutableSet<Cell> = HashSet<Cell>()
        for (cell in trees.keys) checkCell(map, cell)
        for (cell in bushes.keys) {
            checkCell(map, cell)
            require(!trees.containsKey(cell)) { "Arbusto superpuesto" }
        }
        for ((cell, pile) in piles) {
            checkCell(map, cell)
            checkId(ids, pile.id, nextId)
            require(pile.units <= catalog.items.getValue(pile.resource).stackLimit) { "Pila excedida en $cell" }
        }
        require(stockpiles.keys.containsAll(stockPriorities.keys)) { "Prioridad sin acopio" }
        for ((cell, tree) in trees) {
            require(tree.progress < catalog.deposits.getValue(ContentCatalog.Deposit.TREE).work) { "Tala inválida en $cell" }
        }
        for ((cell, rock) in rocks) {
            require(rock.progress < catalog.deposits.getValue(ContentCatalog.Deposit.ROCK).work) { "Extracción inválida en $cell" }
        }
        for (cell in stockpiles.keys) checkCell(map, cell)
        for (cell in rocks.keys) {
            checkCell(map, cell)
            require(
                !(trees.containsKey(cell) ||
                    bushes.containsKey(cell) ||
                    stockpiles.containsKey(cell) ||
                    foodPlots.containsKey(cell))
            ) {
                "Roca superpuesta"
            }
        }
        for (pending in pendingReturns) {
            require(pending.units <= Economy.STACK_LIMIT) { "Devolución excedida, ID ${pending.id}" }
            checkCell(map, pending.anchor)
            checkId(ids, pending.id, nextId)
        }
        val doorIds: MutableSet<Long> = HashSet<Long>()
        for (site in buildings) {
            checkId(ids, site.id, nextId)
            require(site.definition == catalog.buildings.getValue(site.type)) { "Catálogo de obra incompatible, ID ${site.id}" }
            if (site.delivered > 0) checkId(ids, site.materialId, nextId)
            sites.put(site.id, site)
            if (site.complete && site.layout().door != null) doorIds.add(site.id)
            val dismantleProgress = dismantling.get(site.id)
            require(
                !(dismantleProgress != null &&
                    (!site.complete ||
                        dismantleProgress < 0 ||
                        dismantleProgress > site.definition.dismantleWork))
            ) {
                "Desmontaje inválido"
            }
            if (site.complete && site.type == BuildingType.COOP)
                coops.add(site.layout().inside.first())
            for (cell in site.layout().footprint) {
                checkCell(map, cell)
                require((if (site.type.isFloor) floors else occupied).add(cell)) {
                    "Edificios superpuestos"
                }
                if (site.complete && !site.type.isFloor) finishedFootprints.add(cell)
                require(
                    !((!site.complete || dismantleProgress != null || site.delivered > 0) &&
                        !activeWorks.add(cell))
                ) {
                    "Obras superpuestas"
                }
                require(!(site.complete && rocks.containsKey(cell))) { "Roca superpuesta" }
                require(!site.complete || cell !in map.groundWear) { "Desgaste bajo una construcción" }
            }
        }
        require(!(doorIds != doors.keys || !sites.keys.containsAll(dismantling.keys))) {
            "Puerta o desmontaje sin edificio"
        }
        for ((cell, plot) in foodPlots) {
            require(plot.definition == catalog.crops.getValue(plot.kind)) { "Catálogo de cultivo incompatible en $cell" }
            checkCell(map, cell)
            require(cell !in map.groundWear) { "Desgaste bajo un cultivo" }
            require(
                !(trees.containsKey(cell) ||
                    bushes.containsKey(cell) ||
                    stockpiles.containsKey(cell) ||
                    (if (plot.kind == FoodPlot.Kind.COOP) !coops.remove(cell)
                    else finishedFootprints.contains(cell)))
            ) {
                "Parcela superpuesta o gallinero inválido"
            }
        }
        require(coops.isEmpty()) { "Faltan los nidos del gallinero" }
        for ((cell, amount) in forageConsumed) {
            checkCell(map, cell)
            require(amount in 1..3) { "Consumo de forraje inválido" }
        }
        val residents = mutableMapOf<Long, Int>()
        for (hen in hens) {
            checkId(ids, hen.id, nextId)
            checkCell(map, hen.position)
            hen.destination?.let { checkCell(map, it) }
            hen.homeId?.let { id ->
                val home = sites[id]
                require(home != null && home.complete && home.type == BuildingType.COOP) {
                    "Gallina con hogar inválido"
                }
                residents.merge(id, 1, Int::plus)
            }
            hen.navigation?.let { validateNavigation(hen.position, it, map) }
        }
        for (coop in buildings.filter { it.complete && it.type == BuildingType.COOP }) {
            require(residents[coop.id] == catalog.hens.perCoop) { "Faltan ponedoras en el gallinero" }
            require(foodPlots.getValue(coop.layout().inside.first()).growth == 0) {
                "El avance de puesta debe pertenecer a la ponedora"
            }
        }

        val pickups: MutableMap<Cell, Int> = HashMap<Cell, Int>()
        val deliveries: MutableMap<Long, Int> = HashMap<Long, Int>()
        val felling: MutableSet<Cell> = HashSet<Cell>()
        val harvesting: MutableSet<Cell> = HashSet<Cell>()
        val quarrying: MutableSet<Cell> = HashSet<Cell>()
        val reservedStands: MutableMap<Cell, Action> = HashMap<Cell, Action>()
        val peopleById: MutableMap<Long, Colonist> = HashMap<Long, Colonist>()
        var tradeIncoming = 0
        require(tradeRelations.routes.keys.all { id ->
            sites[id]?.let { it.type == BuildingType.TRADE_POST && it.complete } == true
        }) { "Ruta sin puesto comercial" }
        if (tradePact != null) {
            if (tradePact.hasStagedStack()) checkId(ids, tradePact.stagedId, nextId)
            if (tradePact.hasIncomingStack()) checkId(ids, tradePact.incomingId, nextId)
            val post = sites[tradePact.postId]
            val removedPost = tradePact.removedPost
            if (removedPost == null) {
                require(tradeRelations.routes[tradePact.postId]?.partner == tradePact.partner &&
                    post?.type == BuildingType.TRADE_POST && post.complete &&
                    (tradePact.arrivalTick != null || post.id !in dismantling)
                ) { "Puesto comercial inválido" }
            } else {
                require(post == null && tradePact.postId < nextId) { "Puesto de un envío desmontado inválido" }
                checkCell(map, removedPost)
            }
            val arrival = tradePact.arrivalTick
            require(arrival == null || (arrival - tradePact.terms.travelTicks <= tick &&
                (!tradePact.received || arrival <= tick))
            ) { "Fecha de comercio inválida" }
            require(tradePact.terms.wood <= catalog.items.getValue(Resource.WOOD).stackLimit &&
                (arrival == null || tradePact.partner != TradePartner.VALLE_DEL_SAUCE || tradeRelations.valleyDispatched) &&
                (!tradePact.embargoRelief || tradeRelations.embargo != null)
            ) { "Pacto comercial inconsistente" }
        }
        for (person in colonists) {
            checkId(ids, person.id, nextId)
            if (person.cargo > 0) {
                checkId(ids, person.cargoId, nextId)
                require(person.cargo <= catalog.items.getValue(checkNotNull(person.cargoType)).carryLimit) { "Carga excedida, ID ${person.id}" }
            }
            peopleById.put(person.id, person)
            Companion.checkCell(map, person.position)
            val job = person.job
            checkJobCells(map, job)
            job.reservation()?.pickup?.let { cell ->
                require(piles[cell]?.id == job.sourceStackId && job.sourceStackId > 0) { "Reserva de origen inválida, ID ${person.id}" }
            }
            Companion.checkJobCells(map, person.pausedJob)
            if (job.action == Action.REPAIR_TRAIL || person.pausedJob.action == Action.REPAIR_TRAIL) {
                require(person.role == Role.REPAIR) { "Mantenimiento de sendero sin reparador" }
            }
            job.resource?.let {
                require(job.units <= catalog.items.getValue(it).carryLimit) { "Reserva de cantidad inválida, ID ${person.id}" }
            }
            // Storage jobs can share a destination. A bed needs an exclusive reservation.
            if (job.action != Action.IDLE && job.action != Action.EAT && job.reason != JobReason.INFANT_CARE &&
                job.reason != JobReason.MILITARY_TRAINING && job.reason != JobReason.MILITARY_DEFENSE && job.reason != JobReason.BURIAL) {
                val other = reservedStands.putIfAbsent(job.destinationCell, job.action)
                require(!(other != null && (other == Action.REST || job.action == Action.REST))) {
                    "Plaza de descanso reservada dos veces"
                }
            }
            val paused = person.pausedJob
            if (paused.action == Action.DELIVER && paused.buildingId == tradePact?.postId &&
                paused.resource == Resource.FOOD
            ) {
                require(paused.destination == sites.getValue(paused.buildingId).origin &&
                    person.cargoType == Resource.FOOD && person.cargo >= paused.units
                ) { "Carga comercial pausada inválida" }
            }
            if (job.reason == JobReason.INFANT_CARE) {
                require(validInfantCare(person.id, job, WorldCalendar.date(tick))) { "Cuidado infantil inválido" }
            } else if (job.transfers() && job.buildingId == tradePact?.postId && job.resource == Resource.FOOD) {
                require(job.destination == sites.getValue(job.buildingId).origin) {
                    "Destino comercial inválido"
                }
                tradeIncoming += job.units
            } else if (
                (job.transfers() && job.buildingId != 0L) ||
                    job.action == Action.WORK ||
                    job.action == Action.SHELTER ||
                    job.action == Action.DISMANTLE
            ) {
                val target = requireNotNull(sites[job.buildingId]) { "Destino de obra inválido" }
                val stands =
                    when (job.action) {
                        Action.SHELTER -> target.layout().inside
                        Action.DISMANTLE -> target.layout().outsideStands()
                        else -> target.layout().workStands
                    }
                require(stands.contains(job.destination)) { "Destino de obra inválido" }
                val incoming: Int = deliveries.merge(target.id, job.units) { a, b -> a + b }!!
                require(
                    !(incoming + target.delivered > target.cost() ||
                        (job.transfers() && job.resource != target.material()) ||
                        ((job.action == Action.DISMANTLE) != dismantling.containsKey(target.id)))
                ) {
                    "Entrega duplicada"
                }
            }
            when (job.action) {
                Action.CHOP -> {
                    val tree = trees[job.sourceCell]
                    val construction = sites.get(job.buildingId)
                    require(
                        !(tree == null ||
                            !felling.add(job.sourceCell) ||
                            (if (job.buildingId == 0L) !tree.marked
                            else construction == null || construction.complete))
                    ) {
                        "Reserva de tala inválida"
                    }
                }

                Action.HARVEST -> {
                    val bush = bushes.get(job.destination!!)
                    val plot = foodPlots.get(job.destination)
                    val construction = sites.get(job.buildingId)
                    val ready =
                        if (job.buildingId == 0L)
                            (bush != null &&
                                (bush.marked || job.reason.isEmergencyHarvest())) ||
                                (plot != null && plot.units > 0)
                        else
                            (construction != null &&
                                !construction.complete &&
                                construction.layout().footprint.contains(job.destination) &&
                                (bush != null || plot != null))
                    require(!(!ready || !harvesting.add(job.destination))) {
                        "Reserva de recolección inválida"
                    }
                }

                Action.QUARRY -> {
                    val rock = rocks.get(job.source!!)
                    val site = sites.get(job.buildingId)
                    val designated =
                        if (job.buildingId == 0L) rock != null && rock.marked
                        else
                            site != null &&
                                !site.complete &&
                                site.layout().needsClearingAt(job.source)
                    require(
                        !(rock == null ||
                            !designated ||
                            !quarrying.add(job.source) ||
                            !job.source.neighbors().contains(job.destination))
                    ) {
                        "Reserva de extracción inválida"
                    }
                }

                Action.PICK_UP -> {
                    val reserved: Int =
                        pickups.merge(
                            job.sourceCell,
                            job.units,
                        ) { a, b ->
                            a + b
                        }!!
                    require(
                        !(person.cargo != 0 ||
                            reserved >
                                unitsAt(
                                    job.source,
                                    job.resource,
                                ))
                    ) {
                        "La pila no cubre la reserva"
                    }
                }

                Action.DELIVER -> {
                    require(!(job.units > person.cargo || job.resource != person.cargoType)) {
                        "Entrega sin carga"
                    }
                }

                Action.EAT -> {
                    val reserved: Int =
                        pickups.merge(
                            job.destinationCell,
                            job.units,
                        ) { a, b ->
                            a + b
                        }!!
                    require(
                        reserved <=
                            unitsAt(
                                job.destination,
                                Resource.FOOD,
                            )
                    ) {
                        "La pila no cubre la reserva de comida"
                    }
                }

                Action.REST -> {
                    val bed = sites[job.buildingId]
                    require(
                        !(bed == null ||
                            !bed.complete ||
                            !validRestDestination(
                                bed,
                                person,
                                job.destination,
                            ))
                    ) {
                        "Plaza de descanso inválida"
                    }
                }

                else -> {}
            }
        }
        require(tradeIncoming <= (tradePact?.let { it.terms.rations - it.stagedRations } ?: 0)) {
            "Reserva comercial duplicada"
        }
        validatePopulationAndArmy(peopleById, sites, ids, map, nextId, tick)
        val identities = peopleById.keys + population.deceased.keys
        tradePolitics.validate(identities, tick, map)
        tradeRelations.embargo?.let { embargo ->
            require(embargo.startedAt <= tick && (embargo.outcome?.tick ?: 0) <= tick &&
                embargo.reopened == (tick >= embargo.actualReopening)
            ) { "Embargo fuera de la partida" }
        }
        require(tradePact == null || peopleById.keys.containsAll(tradePact.loadingCrew)) { "Colono de carga desconocido" }
        validateTradeConflict(tick, map, nextId, sites, ids)
        for (person in colonists) {
            validateScarcity(person, peopleById, identities, map, tick)
            validateMind(person, identities, map, tick)
        }
        for (entry in relationships) {
            val direction = entry.key
            require(direction.fromId in identities && direction.toId in identities) {
                "Vínculo con colono desconocido"
            }
            val gesture = entry.value.lastFoodGesture
            require(gesture == null || gesture.tick <= tick) {
                "Gesto de comida posterior a la partida"
            }
        }
        if (lastConversation != null) {
            require(
                lastConversation.initiatorId in identities &&
                    lastConversation.listenerId in identities
            ) {
                "Charla con colono desconocido"
            }
            require(lastConversation.tick <= tick) { "Charla posterior a la partida" }
        }
        var previousEntryTick = 1L
        for (entry in chronicle) {
            val validActors = when (entry) {
                is ChronicleEntry.Milestone ->
                    if (entry.kind == ChronicleEntry.Milestone.Kind.MILITARY_VICTORY) entry.actorId in 1 until nextId
                    else entry.actorId in identities
                else -> entry.actorId in identities && entry.otherId in identities && entry.actorId != entry.otherId
            }
            require(validActors) {
                "Participantes de la crónica inválidos"
            }
            require(entry.tick in previousEntryTick..tick) { "Tick de la crónica fuera de orden o de rango" }
            previousEntryTick = entry.tick
        }
        for (entry in navigation.entries) Companion.validateNavigation(
            requireNotNull(peopleById[entry.key]) { "Destino de navegación inválido" },
            entry.value,
            map,
        )
        for (site in buildings) {
            require(!(site.ownerId != 0L && !peopleById.containsKey(site.ownerId))) {
                "Dueño de cama desconocido"
            }
        }
    }

    private fun validInfantCare(carerId: Long, job: Job, date: java.time.LocalDate): Boolean {
        val child = population.residents[job.buildingId] ?: return false
        val parents = population.households[child.householdId]?.adults.orEmpty()
        return child.infantOn(date) && (carerId in parents ||
            parents.all { it in population.deceased } && population.adult(carerId, date))
    }

    private fun validatePopulationAndArmy(
        people: Map<Long, Colonist>,
        sites: Map<Long, Building>,
        ids: MutableSet<Long>,
        map: MapSnapshot,
        nextId: Long,
        tick: Long,
    ) {
        val date = WorldCalendar.date(tick)
        require(population.lastImmigrationWeek in 0..(WorldCalendar.dayIndex(tick) / Population.DAYS_PER_ARRIVAL))
        require(people.keys.containsAll(population.residents.keys) && people.keys.containsAll(army.recruits.keys))
        val known = people.keys + population.deceased.keys
        val graves = mutableSetOf<com.colonystories.simulation.colony.population.Grave>()
        val carriers = mutableSetOf<Long>()
        for ((id, dead) in population.deceased) {
            checkId(ids, id, nextId)
            checkCell(map, dead.location)
            require(dead.deathTick in 0..tick && dead.resident.bornOn <= WorldCalendar.date(dead.deathTick))
            val grave = dead.grave
            require((grave != null) == (dead.carrier != null || dead.buriedOn != null))
            require(!dead.carrying || dead.carrier != null)
            if (grave != null) {
                val site = sites.getValue(grave.cemetery)
                require(graves.add(grave) && site.complete && site.type == BuildingType.CEMETERY && site.id !in dismantling)
                if (dead.buriedOn != null) require(dead.carrier == null && dead.location == site.layout().blocked[grave.slot] &&
                    dead.buriedOn in WorldCalendar.date(dead.deathTick)..date)
                dead.carrier?.let { carrier ->
                    val person = requireNotNull(people[carrier])
                    require(carriers.add(carrier) && person.job.reason == JobReason.BURIAL && population.adult(carrier, date) && carrier !in army.recruits)
                    if (dead.carrying) require(dead.location == person.position && person.job.destination == site.layout().graveAccess(grave.slot))
                }
            }
        }
        require(people.values.none { it.job.reason == JobReason.BURIAL && it.id !in carriers || it.pausedJob.reason == JobReason.BURIAL })
        require(population.histories.all { (id, events) -> id in known && events.all {
            (it.relative == null || it.relative in known) && (it.date == null || it.date <= date)
        } })
        val partners = mutableSetOf<Long>()
        val homes = mutableSetOf<Long>()
        for ((id, household) in population.households) {
            checkId(ids, id, nextId)
            require(household.adults.all { it in population.deceased || it in people && population.adult(it, date) })
            if (household.adults.none { it in population.deceased }) require(household.adults.all(partners::add))
            if (household.dueOn != null) require(household.adults.any { it in people })
            household.homeId?.let { homeId ->
                require(homes.add(homeId) && homeId !in dismantling &&
                    sites[homeId]?.let { it.type == BuildingType.FAMILY_HOME && it.complete } == true)
            }
            require(household.dueOn?.isAfter(date) != false)
        }
        for ((id, resident) in population.residents) {
            require(resident.bornOn <= date && (resident.householdId != null || resident.lessonTicks == 0))
            val arrived = resident.arrivedOn
            val householdId = resident.householdId
            if (arrived != null) require(householdId == null && arrived <= date && resident.adultOn(arrived))
            if (householdId != null) {
                val household = population.households.getValue(householdId)
                require(id > householdId && household.adults.all { it < householdId })
            }
        }
        for (person in people.values) {
            val recruit = army.recruits[person.id]
            if (recruit != null || !population.adult(person.id, date)) require(person.role == Role.FREE)
            if (recruit != null) {
                require(population.adult(person.id, date) && (recruit.lastInterceptAt ?: 0) <= tick)
            }
            for (job in listOf(person.job, person.pausedJob)) {
                if (job.reason == JobReason.INFANT_CARE) require(validInfantCare(person.id, job, date))
                if (job.reason == JobReason.MILITARY_TRAINING) require(recruit != null && !recruit.trained)
                if (job.reason == JobReason.MILITARY_DEFENSE) require(recruit?.trained == true)
                if (job.reason == JobReason.STUDYING || job.reason == JobReason.TEACHING) {
                    require(sites[job.buildingId]?.let { it.type == BuildingType.SCHOOL && it.complete } == true &&
                        job.buildingId !in dismantling)
                    if (job.reason == JobReason.TEACHING) {
                        require(person.role == Role.TEACH && person.workplaceId == job.buildingId) {
                            "Clase asignada a un docente de otra escuela"
                        }
                    }
                }
            }
        }
        army.yard?.let { checkCell(map, it) }
        army.postId?.let { require(sites[it]?.let { post -> post.complete && post.type == BuildingType.TRADE_POST } == true) }
    }

    private fun validateTradeConflict(
        tick: Long,
        map: MapSnapshot,
        nextId: Long,
        sites: Map<Long, Building>,
        ids: MutableSet<Long>,
    ) {
        val conflict = tradeRelations.conflict
        val embargo = tradeRelations.embargo
        val raid = conflict.raid
        require(embargo != null || conflict == TradeConflict()) { "Conflicto comercial sin embargo previo" }
        require(conflict.juncoDispatches >= conflict.tension.ordinal) { "Faltan antecedentes del conflicto comercial" }
        require((conflict.tension == Tension.MOBILIZED) == (raid != null) &&
            (conflict.tension == Tension.CALM) == (conflict.coolsAt == null) &&
            (conflict.coolsAt == null || raid != null || conflict.coolsAt > tick) &&
            (conflict.juncoSuspendedUntil == null ||
                (conflict.juncoSuspendedUntil > tick && conflict.tension == Tension.CALM))
        ) { "Plazos de tensión comercial inválidos" }
        conflict.reliefPostId?.let { id ->
            val post = sites[id]
            require(embargo?.reopened == false && post?.type == BuildingType.TRADE_POST && post.complete &&
                tradeRelations.routes[id]?.partner == TradePartner.VALLE_DEL_SAUCE
            ) {
                "Oferta de reapertura sin puesto o embargo"
            }
        }
        require(conflict.history.size <= TradeConflict.HISTORY_LIMIT &&
            conflict.history.all { embargo != null && it.tick in embargo.startedAt..tick } &&
            conflict.history.zipWithNext().all { (first, next) -> first.tick <= next.tick }
        ) { "Crónica del conflicto inválida" }
        if (raid == null) return
        val target = sites[raid.postId]
        require(target?.type == BuildingType.TRADE_POST && target.complete && target.condition > 0 &&
            raid.mobilizedAt in checkNotNull(embargo).startedAt..tick &&
            (raid.enteredAt == null || (raid.enteredAt <= tick && tick < checkNotNull(raid.endsAt))) &&
            raid.soldiers.zipWithNext().all { (first, next) -> first.id < next.id }
        ) { "Incursión fuera de la partida" }
        require(raid.proximityDamaged.all { id ->
            id < nextId && sites[id]?.let { it.complete && !it.type.isFloor } != false
        }) { "Daño de incursión fuera de la partida" }
        for (soldier in raid.soldiers) {
            checkId(ids, soldier.id, nextId)
            checkCell(map, soldier.position)
            require(soldier.nextStrikeAt == null ||
                (soldier.nextStrikeAt > tick && soldier.position.distanceTo(target.origin) == 1)
            ) { "Ataque fuera de alcance" }
            var previous = soldier.position
            for (step in soldier.route.orEmpty()) {
                checkCell(map, step)
                require(step.distanceTo(previous) == 1) { "Ruta de incursión discontinua" }
                previous = step
            }
            require(soldier.route.isNullOrEmpty() || previous.distanceTo(target.origin) == 1) {
                "Ruta de incursión fuera de alcance"
            }
        }
    }

    enum class Role(val label: String) {
        FREE("Sin oficio fijo"),
        GATHER("Recolección"),
        HAUL("Transporte"),
        LUMBER("Tala"),
        FARM("Agricultura"),
        BUILD("Construcción"),
        TEACH("Docencia"),
        REPAIR("Reparador");

        val hasWorkplace: Boolean get() = this == TEACH || this == REPAIR

        companion object {
            val PROFESSIONS: List<Role> = listOf(GATHER, LUMBER, FARM, HAUL, BUILD, TEACH, REPAIR)
        }
    }

    enum class Gender(val label: String) {
        FEMININE("Femenino"), MASCULINE("Masculino"), NON_BINARY("No binario");

        companion object {
            fun forFounder(id: Long): Gender = if (id % 2 == 1L) FEMININE else MASCULINE

            internal fun forNewResident(id: Long): Gender = when (id % 7) {
                0L -> NON_BINARY
                else -> forFounder(id)
            }
        }
    }

    enum class ProfessionInterest(val label: String) {
        DISLIKES("No le gusta"),
        INDIFFERENT("Le da igual"),
        LIKES("Le gusta"),
        PASSIONATE("Le apasiona");

        companion object {
            internal fun fromRoll(roll: Int): ProfessionInterest {
                if (roll < 18) return DISLIKES
                if (roll < 50) return INDIFFERENT
                if (roll < 90) return LIKES
                return PASSIONATE
            }
        }
    }

    enum class Action {
        IDLE,
        CHOP,
        HARVEST,
        PICK_UP,
        DELIVER,
        EAT,
        REST,
        WORK,
        SHELTER,
        MOVE,
        QUARRY,
        DISMANTLE,
        REPAIR_TRAIL;

        fun interruptsWork(): Boolean {
            return this == EAT || this == REST
        }
    }

    enum class JobReason {
        NONE,
        ONGOING_WORK,
        OWN_PROFESSION,
        PREFERRED_WORK,
        HELPING,
        AVAILABLE_WORK,
        CRITICAL_HUNGER,
        FATIGUE,
        CLEAR_PATH,
        SHELTER,
        SECURE_CARGO,
        EMERGENCY_HARVEST,
        FOOD_SHORTAGE,
        INFANT_CARE,
        MILITARY_TRAINING,
        MILITARY_DEFENSE,
        TEACHING,
        STUDYING,
        BURIAL;

        internal fun isEmergencyHarvest(): Boolean {
            return this == EMERGENCY_HARVEST || this == FOOD_SHORTAGE
        }

        fun outsideProfession(): Boolean {
            return this == PREFERRED_WORK || this == HELPING
        }

        fun chosenWork(): Boolean {
            return this == OWN_PROFESSION || this == AVAILABLE_WORK || outsideProfession()
        }
    }

    /** A work assignment and the current step. Reservations are held separately by the colony. */
    @ConsistentCopyVisibility
    data class Job private constructor(val assignment: Assignment, val plan: Plan) {
        constructor(
            action: Action,
            buildingId: Long,
            source: Cell?,
            destination: Cell?,
            units: Int,
            resource: Resource? = if (units == 0) null else Resource.WOOD,
            reason: JobReason = when (action) {
                Action.IDLE -> JobReason.NONE
                Action.EAT -> JobReason.CRITICAL_HUNGER
                Action.REST -> JobReason.FATIGUE
                Action.MOVE -> JobReason.CLEAR_PATH
                Action.SHELTER -> JobReason.SHELTER
                else -> JobReason.ONGOING_WORK
            },
            sourceStackId: Long = 0,
        ) : this(
            Assignment(if (action == Action.PICK_UP) Action.DELIVER else action, buildingId, reason),
            Plan(action, source, destination, units, resource, sourceStackId),
        )

        data class Assignment(val task: Action, val buildingId: Long, val reason: JobReason)

        data class Plan(
            val step: Action, val source: Cell?, val destination: Cell?,
            val units: Int, val resource: Resource?, val sourceStackId: Long,
        ) {
            fun nextGoal(): Cell? = if (step == Action.PICK_UP) source else destination
        }

        data class Reservation(
            val pickup: Cell?, val stackId: Long, val storage: Cell?, val stand: Cell?,
            val buildingId: Long, val units: Int, val resource: Resource?,
        )

        val action: Action get() = plan.step
        val buildingId: Long get() = assignment.buildingId
        val source: Cell? = plan.source
        val destination: Cell? = plan.destination
        val units: Int get() = plan.units
        val resource: Resource? get() = plan.resource
        val sourceStackId: Long get() = plan.sourceStackId
        val reason: JobReason get() = assignment.reason

        private val claim: Reservation? = if (action == Action.IDLE || action == Action.MOVE) null else {
            val pickup = when (action) {
                Action.PICK_UP -> source
                Action.EAT -> destination
                else -> null
            }
            val storage = if (transfers() && buildingId == 0L) destination else null
            val stand = destination.takeUnless { action == Action.EAT || reason == JobReason.INFANT_CARE }
            Reservation(pickup, sourceStackId, storage, stand, buildingId, units, resource)
        }

        fun reservation(): Reservation? = claim

        internal fun withSourceStack(id: Long): Job = copy(plan = plan.copy(sourceStackId = id))

        internal val sourceCell: Cell
            get() = checkNotNull(source)

        internal val destinationCell: Cell
            get() = checkNotNull(destination)

        internal val reservedResource: Resource
            get() = checkNotNull(resource)

        fun nextGoal(): Cell? {
            return plan.nextGoal()
        }

        fun physicalWork(): Boolean = when (action) {
            Action.MOVE -> true
            Action.PICK_UP, Action.DELIVER -> reason != JobReason.INFANT_CARE
            Action.HARVEST -> !reason.isEmergencyHarvest()
            Action.CHOP, Action.QUARRY, Action.WORK, Action.REPAIR_TRAIL, Action.DISMANTLE -> true
            Action.IDLE, Action.EAT, Action.REST, Action.SHELTER -> false
        }

        fun transfers(): Boolean {
            return action == Action.PICK_UP || action == Action.DELIVER
        }

        fun withReason(choice: JobReason): Job = copy(assignment = assignment.copy(reason = choice))

        init {

            val usesResource =
                action == Action.PICK_UP || action == Action.DELIVER || action == Action.EAT
            val usesBuilding =
                action == Action.CHOP ||
                    action == Action.HARVEST ||
                    action == Action.PICK_UP ||
                    action == Action.DELIVER ||
                    action == Action.WORK ||
                    action == Action.SHELTER ||
                    action == Action.REST ||
                    action == Action.QUARRY ||
                    action == Action.DISMANTLE
            require(
                !((action == Action.IDLE) != (destination == null) ||
                    (action == Action.IDLE) != (reason == JobReason.NONE) ||
                    (reason.isEmergencyHarvest() &&
                        (action != Action.HARVEST || buildingId != 0L)) ||
                    ((action == Action.PICK_UP ||
                        action == Action.CHOP ||
                        action == Action.QUARRY) != (source != null)) ||
                    buildingId < 0 || sourceStackId < 0 || (sourceStackId != 0L && action != Action.PICK_UP && action != Action.EAT) ||
                    (!usesBuilding && buildingId != 0L) ||
                    ((reason == JobReason.STUDYING || reason == JobReason.TEACHING) && (action != Action.SHELTER || buildingId == 0L)) ||
                    (reason == JobReason.INFANT_CARE && (!transfers() || buildingId == 0L || resource != Resource.FOOD || units != 1)) ||
                    ((reason == JobReason.MILITARY_TRAINING || reason == JobReason.MILITARY_DEFENSE) && action != Action.MOVE) ||
                    ((action == Action.REST || action == Action.DISMANTLE) && buildingId == 0L) ||
                    units < 0 ||
                    units > Economy.CARRY_LIMIT ||
                    usesResource != (units > 0) ||
                    usesResource != (resource != null) ||
                    (action == Action.EAT && (units != 1 || resource != Resource.FOOD)))
            ) {
                "Reserva inválida"
            }
        }

        companion object {
            val IDLE: Job = Job(Action.IDLE, 0, null, null, 0)
        }
    }

    @ConsistentCopyVisibility
    data class Colonist
    private constructor(
        val id: Long,
        val name: String,
        val position: Cell,
        val role: Role,
        val cargoType: Resource?,
        val cargo: Int,
        val job: Job,
        val hunger: Int,
        val health: Int,
        val pausedJob: Job,
        val experience: Map<Role, Int> = emptyMap(),
        val boldnessAdjustment: Int = 0,
        val fatigue: Int = 0,
        val scarcity: ScarcityMemory = ScarcityMemory.EMPTY,
        val mind: MindState = MindState.EMPTY,
        val importedWood: Int = 0,
        val cargoId: Long = 0,
        val gender: Gender = Gender.forFounder(id),
        val workplaceId: Long = 0,
    ) {
        constructor(
            id: Long,
            name: String,
            position: Cell,
            role: Role,
            cargo: Int,
            job: Job,
        ) : this(
            id,
            name,
            position,
            role,
            if (cargo == 0) null else Resource.WOOD,
            cargo,
            job,
            0,
            MAX_HEALTH,
            Job.IDLE,
        )

        fun professionInterests(seed: Long): MutableMap<Role, ProfessionInterest> {
            val interests: MutableMap<Role, ProfessionInterest> =
                EnumMap<Role, ProfessionInterest>(Role::class.java)
            val random = StatefulRandom(seed xor id)
            for (profession in Role.PROFESSIONS) {
                interests.put(profession, ProfessionInterest.fromRoll(random.nextInt(100)))
            }
            return immutableMap(interests)
        }

        fun experienceIn(profession: Role): Int {
            return experience.getOrDefault(profession, 0)
        }

        fun levelIn(profession: Role): Int {
            return 1 + experienceIn(profession) / EXPERIENCE_PER_LEVEL
        }

        private fun initialBoldness(seed: Long): Int {
            // A separate roll keeps existing interests and the world's random sequence unchanged.
            return 1 + StatefulRandom(seed xor id xor -0x2e4ab5cd2e6d12fdL).nextInt(3)
        }

        fun boldness(seed: Long): Int {
            return (initialBoldness(seed) + boldnessAdjustment).coerceIn(0, 4)
        }

        private fun adjustedBoldness(seed: Long, change: Int): Int =
            (boldness(seed) + change).coerceIn(0, 4) - initialBoldness(seed)

        fun sharingPredisposition(seed: Long): Int {
            return 1 + StatefulRandom(seed xor id xor -0x5f89e29b87429bd1L).nextInt(2)
        }

        fun generosity(seed: Long): Int {
            return (sharingPredisposition(seed) + scarcity.generosityAdjustment).coerceIn(0, 4)
        }

        private fun initialDuty(seed: Long): Int {
            return 1 + StatefulRandom(seed xor id xor 0x4CF5AD432745937FL).nextInt(2)
        }

        fun duty(seed: Long): Int {
            return min(3, initialDuty(seed) + mind.duty.gains)
        }

        fun effectiveDuty(seed: Long, tick: Long): Int {
            return min(3, duty(seed) + mind.dutyGuilt(tick))
        }

        private fun adjustedGenerosity(seed: Long, change: Int): Int {
            val initial = sharingPredisposition(seed)
            val current = (initial + scarcity.generosityAdjustment).coerceIn(0, 4)
            return (current + change).coerceIn(0, 4) - initial
        }

        fun learnFromSharing(seed: Long): Colonist {
            val memory = scarcity.withGenerosityAdjustment(adjustedGenerosity(seed, 1))
            return if (memory === scarcity) this else withScarcity(memory)
        }

        fun receiveShare(giver: Long, seed: Long, tick: Long): Colonist {
            var memory = scarcity.receiveShare(giver)
            if (
                mind.dynamics.identificationFigure == 0L && memory.sharesReceived.get(giver)!! >= 2
            ) {
                memory = memory.withGenerosityAdjustment(adjustedGenerosity(seed, 1))
                return copy(
                    scarcity = memory,
                    boldnessAdjustment = adjustedBoldness(seed, 1),
                    mind = mind.withIdentification(giver, tick),
                )
            }
            return withScarcity(memory)
        }

        fun learnFrom(intention: Job, seed: Long, change: Int): Colonist {
            var updatedMind =
                if (change > 0) mind.completeWork(intention, initialDuty(seed)) else mind
            if (intention.reason.chosenWork()) {
                updatedMind =
                    updatedMind.note(
                        MindState.Decision.WORK,
                        if (change > 0) "Completó el trabajo." else "Perdió la ruta al trabajo.",
                    )
            }
            if (!intention.reason.outsideProfession()) return withMind(updatedMind)
            val next = adjustedBoldness(seed, change)
            if (next != boldnessAdjustment) {
                val experience = if (change > 0)
                    "Ganar experiencia fuera de su oficio aumentó su osadía."
                else
                    "Perder la ruta a un trabajo fuera de su oficio redujo su osadía."
                updatedMind = updatedMind.note(MindState.Decision.WORK, experience)
            }
            if (next == boldnessAdjustment) return withMind(updatedMind)
            return copy(boldnessAdjustment = next, mind = updatedMind)
        }

        fun gainExperience(profession: Role, points: Int): Colonist {
            if (points == 0) return this
            val total =
                minOf(Int.MAX_VALUE.toLong(), experienceIn(profession).toLong() + points).toInt()
            return copy(experience = immutableMap(experience + (profession to total)))
        }

        internal fun withJobs(active: Job, paused: Job): Colonist = copy(job = active, pausedJob = paused)

        fun assign(next: Job): Colonist = copy(job = next, pausedJob = Job.IDLE)

        fun move(cell: Cell): Colonist = copy(position = cell)

        internal fun identifyCargo(allocate: () -> Long): Colonist =
            if (cargo > 0 && cargoId == 0L) copy(cargoId = allocate()) else this

        fun carry(
            resource: Resource?,
            units: Int,
            next: Job,
            importedWood: Int = if (resource == cargoType) minOf(this.importedWood, units) else 0,
            stackId: Long = cargoId,
        ): Colonist =
            copy(
                cargoType = if (units == 0) null else resource,
                cargo = units,
                cargoId = if (units == 0) 0 else stackId,
                importedWood = importedWood,
                job = next,
                pausedJob = Job.IDLE,
            )

        fun changeRole(next: Role): Colonist {
            val active = if (job.action.interruptsWork()) job else Job.IDLE
            return copy(role = next, job = active, pausedJob = Job.IDLE, workplaceId = 0)
        }

        fun takeProfession(next: Role): Colonist = copy(role = next, workplaceId = 0)

        fun takeWorkplace(building: Building): Colonist =
            copy(role = checkNotNull(building.workplaceRole), workplaceId = building.id)

        fun updateNeeds(tick: Long, seed: Long): Colonist {
            val nextHunger = min(MAX_HUNGER, hunger + 1)
            var nextHealth = health
            if (nextHunger == MAX_HUNGER) nextHealth = max(0, health - 1)
            else if (nextHunger < HUNGER_CRITICAL) nextHealth = min(MAX_HEALTH, health + 1)
            if (nextHunger == hunger && nextHealth == health) return this
            if (hunger < MAX_HUNGER && nextHunger == MAX_HUNGER) {
                return copy(
                    hunger = nextHunger,
                    health = nextHealth,
                    boldnessAdjustment = adjustedBoldness(seed, -1),
                    scarcity = scarcity.rememberHunger(tick)
                        .withGenerosityAdjustment(adjustedGenerosity(seed, -1)),
                )
            }
            return copy(hunger = nextHunger, health = nextHealth)
        }

        fun inBed(): Boolean {
            return job.action == Action.REST && position == job.destination
        }

        fun withFatigue(next: Int): Colonist = if (next == fatigue) this else copy(fatigue = next)

        fun pauseFor(interruption: Job): Colonist {
            val previous = if (job.action.interruptsWork()) pausedJob else job
            return copy(job = interruption, pausedJob = previous)
        }

        fun finishMeal(): Colonist = copy(hunger = 0)

        fun withScarcity(memory: ScarcityMemory): Colonist = copy(scarcity = memory)

        fun withMind(next: MindState): Colonist = if (next === mind) this else copy(mind = next)

        fun clearPausedJob(): Colonist = assign(job)

        init {
            validateProfessionCounts(experience)
            require(
                !(id < 1 ||
                    cargo < 0 || cargoId < 0 || (cargo == 0 && cargoId != 0L) ||
                    cargo > Economy.CARRY_LIMIT ||
                    importedWood !in 0..cargo ||
                    (importedWood != 0 && cargoType != Resource.WOOD) ||
                    (cargo == 0) != (cargoType == null) ||
                    hunger < 0 ||
                    hunger > MAX_HUNGER ||
                    health < 0 ||
                    health > MAX_HEALTH ||
                    fatigue < 0 ||
                    fatigue > MAX_FATIGUE ||
                    boldnessAdjustment < -3 ||
                    boldnessAdjustment > 3 ||
                    workplaceId < 0 || (workplaceId > 0 && !role.hasWorkplace) || (role == Role.REPAIR && workplaceId == 0L) ||
                    pausedJob.action.interruptsWork() ||
                    (!job.action.interruptsWork() && pausedJob.action != Action.IDLE))
            ) {
                "Colono inválido"
            }
        }

        companion object {
            private const val EXPERIENCE_PER_LEVEL = 20

            operator fun invoke(
                id: Long,
                name: String,
                position: Cell,
                role: Role,
                cargoType: Resource?,
                cargo: Int,
                job: Job,
                hunger: Int,
                health: Int,
                pausedJob: Job,
                experience: Map<Role, Int> = emptyMap(),
                boldnessAdjustment: Int = 0,
                fatigue: Int = 0,
                scarcity: ScarcityMemory = ScarcityMemory.EMPTY,
                mind: MindState = MindState.EMPTY,
                importedWood: Int = 0,
                cargoId: Long = 0,
                gender: Gender = Gender.forFounder(id),
                workplaceId: Long = 0,
            ): Colonist =
                Colonist(
                    id,
                    name,
                    position,
                    role,
                    cargoType,
                    cargo,
                    job,
                    hunger,
                    health,
                    pausedJob,
                    immutableMap(experience),
                    boldnessAdjustment,
                    fatigue,
                    scarcity,
                    mind,
                    importedWood,
                    cargoId,
                    gender,
                    workplaceId,
                )
        }
    }

    enum class DoorState {
        CLOSED,
        AUTO_OPEN,
        HELD_OPEN,
        CLOSING;

        fun open(): Boolean {
            return this != CLOSED
        }
    }

    data class PendingReturn(val anchor: Cell, val material: Resource, val units: Int, val importedWood: Int = 0, val id: Long = 0) {
        init {

            require(!(units <= 0 || units > Economy.STACK_LIMIT || id < 0)) { "Devolución inválida" }
            require(importedWood in 0..units && (importedWood == 0 || material == Resource.WOOD)) {
                "Devolución de madera importada inválida"
            }
        }
    }

    data class Building
    constructor(
        val id: Long,
        val type: BuildingType,
        val origin: Cell,
        val rotation: Int,
        val complete: Boolean,
        val delivered: Int,
        val progress: Int,
        val condition: Int,
        val ownerId: Long = 0,
        val importedWood: Int = 0,
        val definition: ContentCatalog.BuildingDefinition = type.definition(),
        val materialId: Long = 0,
        val workplaceSlots: Int = 0,
    ) {
        val workplaceRole: Role?
            get() = when (type) {
                BuildingType.SCHOOL -> Role.TEACH
                BuildingType.REPAIR_WORKSHOP -> Role.REPAIR
                else -> null
            }

        fun width(): Int = if (rotation % 2 == 0) definition.width else definition.height

        fun height(): Int = if (rotation % 2 == 0) definition.height else definition.width

        fun layout(): BuildingType.Layout {
            return type.layout(origin, rotation, definition)
        }

        fun needsRepair(): Boolean {
            return complete && condition < FULL_CONDITION * 3 / 4
        }

        fun cost(): Int {
            return if (complete) (if (type.isFloor) definition.units else REPAIR_WOOD) else definition.units
        }

        fun material(): Resource {
            return if (complete && !type.isFloor) Resource.WOOD else definition.material
        }

        fun workNeeded(): Int {
            return if (complete && !type.isFloor) REPAIR_WORK else definition.work
        }

        fun suppliedWork(): Int {
            if (cost() == 0) return workNeeded()
            if (complete && !type.isFloor && delivered < cost()) return 0
            return workNeeded() * delivered / cost()
        }

        fun receive(units: Int, imported: Int, stackId: Long): Building =
            copy(delivered = delivered + units, importedWood = importedWood + imported, materialId = if (delivered == 0) stackId else materialId)

        fun wear(uses: Int): Building =
            copy(complete = true, condition = maxOf(0, condition - uses))

        fun work(): Building =
            if (progress + 1 == workNeeded()) {
                copy(complete = true, delivered = 0, progress = 0, condition = FULL_CONDITION, importedWood = 0, materialId = 0)
            } else {
                copy(progress = progress + 1)
            }

        fun withOwner(ownerId: Long): Building = copy(ownerId = ownerId)

        init {

            require(
                !(id < 1 ||
                    rotation < 0 ||
                    rotation > 3 ||
                    delivered < 0 || materialId < 0 || (delivered == 0 && materialId != 0L) ||
                    delivered > cost() ||
                    importedWood !in 0..delivered ||
                    (importedWood != 0 && material() != Resource.WOOD) ||
                    progress < 0 ||
                    progress >= workNeeded() ||
                    progress > suppliedWork() ||
                    condition < 0 ||
                    condition > FULL_CONDITION ||
                    workplaceSlots < 0 || (workplaceSlots != 0 && (workplaceRole == null || !complete)) ||
                    ownerId < 0 ||
                    (ownerId != 0L && (type != BuildingType.BED || !complete)))
            ) {
                "Edificio inválido"
            }
        }

    }

    init {
        require(chronicle.size <= CHRONICLE_LIMIT) { "Demasiadas entradas en la crónica" }
        validateProfessionCounts(professionSlots)
        require(professionSlots.keys.none(Role::hasWorkplace)) { "Los cupos de estos oficios se configuran en cada edificio" }
        val workplaces = buildings.filter { it.complete && it.workplaceRole != null && it.id !in dismantling }.associateBy(Building::id)
        val staff = colonists.filter { it.role.hasWorkplace }.groupBy(Colonist::workplaceId)
        require(staff.all { (buildingId, employees) ->
            val building = workplaces[buildingId] ?: return@all false
            employees.size <= building.workplaceSlots && employees.all { it.role == building.workplaceRole }
        }) {
            "El lugar de trabajo supera su cupo o no está disponible"
        }
        if (professionSlots.isNotEmpty()) {
            for (role in Role.PROFESSIONS.filterNot(Role::hasWorkplace)) {
                require(occupiedSlots(role) <= professionSlots.getOrDefault(role, 0)) {
                    "Hay más colonos que puestos de ${role.label}"
                }
            }
        }
    }

    companion object {
        const val FULL_CONDITION: Int = 10000
        const val DAILY_BUILDING_WEAR: Int = FULL_CONDITION / 100
        const val REPAIR_WOOD: Int = 2
        const val REPAIR_WORK: Int = 16
        const val HUNGER_CRITICAL: Int = 360
        const val MAX_HUNGER: Int = 600
        const val MAX_HEALTH: Int = 100
        const val FATIGUE_REST_THRESHOLD: Int = 90
        const val MAX_FATIGUE: Int = 120
        const val REST_RECOVERY: Int = 6
        const val CHRONICLE_LIMIT: Int = 32

        operator fun invoke(
            trees: Map<Cell, Tree>,
            bushes: Map<Cell, Bush>,
            piles: Map<Cell, ItemStack>,
            stockpiles: Map<Cell, Stockpile>,
            buildings: List<Building>,
            colonists: List<Colonist>,
            foodPlots: Map<Cell, FoodPlot> = emptyMap(),
            professionSlots: Map<Role, Int> = emptyMap(),
            rocks: Map<Cell, Rock> = emptyMap(),
            doors: Map<Long, DoorState> = initialDoors(buildings),
            dismantling: Map<Long, Int> = emptyMap(),
            pendingReturns: List<PendingReturn> = emptyList(),
            navigation: Map<Long, NavigationSnapshot> = emptyMap(),
            relationships: Map<Relationship.Direction, Relationship> = emptyMap(),
            lastConversation: Conversation? = null,
            chronicle: List<ChronicleEntry> = emptyList(),
            hens: List<HenSnapshot> = emptyList(),
            forageConsumed: Map<Cell, Int> = emptyMap(),
            tradePact: TradePact? = null,
            tradePolitics: TradePolitics = TradePolitics.EMPTY,
            stockPriorities: Map<Cell, StockPriority> = emptyMap(),
            tradeRelations: TradeRelations = TradeRelations(),
            population: Population = Population(),
            army: Army = Army(),
        ): ColonySnapshot =
            ColonySnapshot(
                sortedSnapshot(trees),
                sortedSnapshot(bushes),
                sortedSnapshot(piles),
                sortedSnapshot(stockpiles),
                immutableList(buildings),
                immutableList(colonists),
                sortedSnapshot(foodPlots),
                immutableMap(professionSlots),
                sortedSnapshot(rocks),
                sortedSnapshot(doors),
                sortedSnapshot(dismantling),
                immutableList(pendingReturns),
                immutableMap(navigation),
                immutableMap(relationships),
                lastConversation,
                immutableList(chronicle),
                immutableList(hens.sortedBy { it.id }),
                sortedSnapshot(forageConsumed),
                tradePact,
                tradePolitics,
                sortedSnapshot(stockPriorities.filterValues { it != StockPriority.NORMAL }),
                tradeRelations.copy(routes = immutableMap(tradeRelations.routes)),
                population.copy(
                    residents = sortedSnapshot(population.residents), households = sortedSnapshot(population.households),
                    deceased = sortedSnapshot(population.deceased.mapValues { (_, dead) -> dead.copy(experience = immutableMap(dead.experience)) }),
                    histories = sortedSnapshot(population.histories.mapValues { immutableList(it.value) }),
                ),
                army.copy(recruits = sortedSnapshot(army.recruits)),
            )

        private fun <K : Comparable<K>, V> sortedSnapshot(entries: Map<K, V>): Map<K, V> =
            Collections.unmodifiableMap(TreeMap(entries))

        private fun initialDoors(buildings: List<Building>): Map<Long, DoorState> {
            val doors: MutableMap<Long, DoorState> = TreeMap<Long, DoorState>()
            for (site in buildings) {
                if (site.complete && site.layout().door != null)
                    doors.put(site.id, DoorState.HELD_OPEN)
            }
            return doors
        }

        private fun occupiedSlots(colonists: List<Colonist>, role: Role): Int {
            return colonists.count { it.role == role }
        }

        private fun validateProfessionCounts(counts: Map<Role, Int>) {
            for (entry in counts.entries) {
                require(!(entry.key == Role.FREE || entry.value <= 0)) {
                    "Cantidad inválida para el oficio " + entry.key.label
                }
            }
        }

        private fun validateNavigation(
            person: Colonist,
            state: NavigationSnapshot,
            map: MapSnapshot,
        ) {
            require(person.job.action == Action.IDLE || state.goal == person.job.nextGoal()) {
                "Destino de navegación inválido"
            }
            validateNavigation(person.position, state, map, colonist = true)
        }

        private fun validateNavigation(
            position: Cell,
            state: NavigationSnapshot,
            map: MapSnapshot,
            colonist: Boolean = false,
        ) {
            require(state.goal != position) { "Destino de navegación inválido" }
            checkCell(map, state.goal)
            var previous = position
            val steps: MutableSet<Cell> = HashSet<Cell>()
            steps.add(previous)
            for (step in state.route) {
                checkCell(map, step)
                require(!(step.distanceTo(previous) != 1 || !steps.add(step))) {
                    "Paso de navegación inválido"
                }
                previous = step
            }
            val pointsPerTick = if (colonist) NavigationSnapshot.COLONIST_POINTS_PER_TICK else 1
            require(state.stepProgress < Terrain.MAX_MOVEMENT_TICKS * pointsPerTick) {
                "Avance de navegación inválido"
            }
            if (state.search.isEmpty()) return
            val origin: Visit = state.search.first()
            require(
                !((origin.cell != position) ||
                    origin.previous != null ||
                    !origin.explored ||
                    state.search.all(Visit::explored))
            ) {
                "Búsqueda de navegación inválida"
            }
            val visits: MutableMap<Cell, Visit> = HashMap<Cell, Visit>()
            for (visit in state.search) {
                checkCell(map, visit.cell)
                require(
                    !(visits.put(
                        visit.cell,
                        visit,
                    ) != null || (visit.explored && visit.cell == state.goal))
                ) {
                    "Visita de navegación duplicada o terminada"
                }
            }
            for (visit in state.search.subList(1, state.search.size)) {
                val parent = visits[visit.previous]
                require(
                    !(parent == null ||
                        !parent.explored ||
                        visit.cell.distanceTo(parent.cell) != 1 ||
                        visit.ticks <= parent.ticks ||
                        visit.ticks - parent.ticks > (Terrain.MAX_MOVEMENT_TICKS + 1) * pointsPerTick)
                ) {
                    "Origen de visita de navegación inválido"
                }
                val marked = colonist && (map.groundWear[visit.cell]?.intensity ?: 0) > 0
                require(visit.markedSteps == parent.markedSteps + if (marked) 1 else 0) {
                    "Puntuación de visita de navegación inválida"
                }
            }
        }

        private fun validRestDestination(
            bed: Building,
            person: Colonist,
            destination: Cell?,
        ): Boolean {
            return when (bed.type) {
                BuildingType.CABIN -> bed.layout().inside.contains(destination)
                BuildingType.FAMILY_HOME -> destination in bed.layout().inside.take(Population.FAMILY_PLACES)
                BuildingType.BED ->
                    (bed.ownerId == 0L || bed.ownerId == person.id) &&
                        bed.layout().footprint.first() == destination

                else -> false
            }
        }

        private fun validateScarcity(
            person: Colonist,
            people: Map<Long, Colonist>,
            identities: Set<Long>,
            map: MapSnapshot,
            tick: Long,
        ) {
            val memory = person.scarcity
            require(
                !(!memory.maximumHungerTicks.isEmpty() && memory.maximumHungerTicks.last() > tick)
            ) {
                "Recuerdo de hambre posterior a la partida"
            }
            for (giver in memory.sharesReceived.keys) {
                require(!(giver == person.id || giver !in identities)) {
                    "Donante de ración inválido"
                }
            }
            val decision = memory.lastDecision
            if (decision == null) return
            checkCell(map, decision.ration)
            val other = people[decision.otherId]
            require(!(decision.tick > tick || decision.otherId !in identities || decision.otherId == person.id)) {
                "Decisión sobre la última ración inválida"
            }
            require(
                !(decision.status == RationDecision.Status.PENDING &&
                    (other?.job?.action != Action.EAT || other.job.destination != decision.ration))
            ) {
                "Cesión pendiente sin reserva de comida"
            }
        }

        private fun checkJobCells(map: MapSnapshot, job: Job) {
            if (job.destination != null) checkCell(map, job.destination)
            if (job.source != null) checkCell(map, job.source)
        }

        private fun validateMind(
            person: Colonist,
            identities: Set<Long>,
            map: MapSnapshot,
            tick: Long,
        ) {
            val mind = person.mind
            for (memory in mind.food) {
                checkCell(map, memory.cell)
                require(memory.seenTick <= tick) { "Recuerdo posterior a la partida" }
            }
            checkJobCells(map, mind.duty.postponed)
            val dynamics = mind.dynamics
            if (dynamics.substitutionTarget != null) {
                checkCell(map, dynamics.substitutionTarget)
                require(!(!mind.isSubstitute(person.job) && !mind.isSubstitute(person.pausedJob))) {
                    "Formación sustitutiva sin trabajo asociado"
                }
            }
            val figure = dynamics.identificationFigure
            val meal = person.scarcity.lastDecision
            require(
                !(mind.solidarityGuiltTick > tick ||
                    mind.duty.guiltTick > tick ||
                    dynamics.repressionTick > tick ||
                    dynamics.identificationTick > tick ||
                    (figure > 0 &&
                        (figure == person.id ||
                            figure !in identities ||
                            person.scarcity.sharesReceived.getOrDefault(figure, 0) < 2)) ||
                    after(mind.ration, tick) ||
                    after(mind.work, tick) ||
                    after(mind.rest, tick) ||
                    after(mind.family, tick) ||
                    after(mind.army, tick) ||
                    after(mind.school, tick) ||
                    (mind.keptMealTick != 0L &&
                        (meal == null ||
                            meal.status != RationDecision.Status.KEPT ||
                            meal.tick != mind.keptMealTick ||
                            person.job.action != Action.EAT ||
                            (meal.ration != person.job.destination))) ||
                    (mind.duty.resting && !person.inBed()))
            ) {
                "Estado mental incompatible con la partida"
            }
        }

        private fun after(trace: MindState.Trace?, tick: Long): Boolean {
            return trace != null && trace.tick > tick
        }

        private fun checkCell(map: MapSnapshot, cell: Cell) {
            require(map.contains(cell.x, cell.y)) { "Entidad fuera del mapa" }
        }

        private fun checkId(ids: MutableSet<Long>, id: Long, nextId: Long) {
            require(!(id >= nextId || !ids.add(id))) { "ID de entidad inconsistente" }
        }
    }
}
