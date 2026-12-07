package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.colony.Colony.TradeOffer
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.PendingReturn
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.work.WorkReservations
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.ColonyBuildings
import com.colonystories.simulation.economy.Economy
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.trade.TradeConflict.Event.Kind
import com.colonystories.simulation.economy.trade.TradeConflict.Tension
import com.colonystories.simulation.economy.trade.TradeEmbargo.Outcome
import com.colonystories.simulation.economy.trade.TradeEmbargo.Response
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.economy.trade.TradePolitics.Reaction
import com.colonystories.simulation.economy.trade.TradeVoteBlocker
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.ColonyNavigation
import com.colonystories.simulation.navigation.Routes
import com.colonystories.simulation.world.WorldCalendar
import kotlin.math.min

/** Administra el pacto comercial, la preparación y llegada del envío, y las reacciones que provoca. */
internal class ColonyTrade(
    state: ColonySnapshot,
    private val buildings: ColonyBuildings,
    private val economy: Economy,
    private val navigation: ColonyNavigation,
    private val reservations: WorkReservations,
    private val raid: ColonyRaid,
    private val woodStackLimit: Int,
) {
    fun removeWorker(id: Long) {
        val active = pact ?: return
        if (id in active.loadingCrew) pact = active.copy(loadingCrew = active.loadingCrew - id)
    }

    var pact = state.tradePact
        private set
    var politics = state.tradePolitics
        private set
    var relations = state.tradeRelations
        private set
    private var conflict: TradeConflict
        get() = relations.conflict
        set(value) { relations = relations.copy(conflict = value) }

    fun offer(postId: Long, partner: TradePartner, people: Collection<Colonist>, tick: Long, load: TradeLoad): TradeOffer {
        val site = buildings[postId]?.takeIf { it.type == BuildingType.TRADE_POST && it.complete }
        val post = site?.takeUnless(buildings::isDismantling)
        val pact = pact
        val route = relations.routes[postId]
        val matchesRoute = route == null || route.partner == partner
        val inventory = relations.inventory(partner)
        val embargo = activeEmbargo()
        val risksEmbargo = matchesRoute && partner == PASO_DEL_JUNCO && relations.valleyDispatched && relations.embargo == null
        val operational = post != null && operational(post)
        val relief = matchesRoute && partner == VALLE_DEL_SAUCE && conflict.reliefPostId == postId && canOfferRelief(tick)
        val largeCargo = route?.readyForLargeShipments == true && matchesRoute &&
            TradeLoad.LARGE.terms(partner, inventory).wood <= woodStackLimit
        val terms = if (relief) partner.terms else load.terms(partner, inventory)
        val free = if (operational) freeDepotRations(checkNotNull(post).origin) else 0
        val restriction = if (relief) null else relations.restriction(partner)
        val blocker = when {
            site == null -> TradeVoteBlocker.POST_UNAVAILABLE
            post == null -> TradeVoteBlocker.POST_DISMANTLING
            !matchesRoute -> TradeVoteBlocker.DIFFERENT_PARTNER
            restriction != null -> TradeVoteBlocker.RESTRICTION
            post.condition == 0 -> TradeVoteBlocker.POST_DAMAGED
            !operational || people.none { navigation.routesFrom(it.position).distance(post.origin) >= 0 } ->
                TradeVoteBlocker.POST_UNREACHABLE
            !pactAvailable() -> TradeVoteBlocker.ACTIVE_SHIPMENT
            load == TradeLoad.LARGE && !largeCargo && !relief -> TradeVoteBlocker.LOAD_LOCKED
            terms.wood > woodStackLimit -> TradeVoteBlocker.WOOD_STACK_LIMIT
            !inventory.hasWoodFor(terms) -> TradeVoteBlocker.NEIGHBOR_WOOD
            !inventory.hasRoomFor(terms) -> TradeVoteBlocker.NEIGHBOR_RATION_SPACE
            free < terms.rations -> TradeVoteBlocker.DEPOT_RATIONS
            else -> null
        }
        return TradeOffer(
            partner, free, pact, blocker, restriction, inventory, embargo, risksEmbargo, conflict, relief,
            operational && route?.partner == VALLE_DEL_SAUCE && embargo != null && conflict.reliefPostId != postId,
            post != null && conflict.tension >= Tension.WARNING,
            post?.condition == 0,
            terms, largeCargo, site?.condition,
        )
    }

    fun assignRoute(postId: Long, partner: TradePartner): Boolean {
        if (post(postId) == null || postId in relations.routes) return false
        relations = relations.withRoute(postId, TradeRoute(partner))
        return true
    }

    private fun post(id: Long): Building? =
        buildings[id]?.takeIf { it.type == BuildingType.TRADE_POST && it.complete && !buildings.isDismantling(it) }

    private fun operational(post: Building): Boolean = post.condition > 0 && navigation.passable(post.origin)

    private fun activeEmbargo(): TradeEmbargo? = relations.embargo?.takeUnless { it.reopened }

    private fun pactAvailable(): Boolean = pact?.received != false

    private fun canOfferRelief(tick: Long): Boolean {
        val embargo = activeEmbargo() ?: return false
        val stock = relations.valleyInventory
        val terms = VALLE_DEL_SAUCE.terms
        return terms.wood <= woodStackLimit && embargo.reopensAt - tick > terms.travelTicks && stock.rations <= 2 &&
            stock.hasWoodFor(terms) && pact?.let { it.embargoRelief && !it.received } != true
    }

    fun negotiate(postId: Long, tick: Long): Boolean {
        val post = post(postId) ?: return false
        if (relations.routes[postId]?.partner != VALLE_DEL_SAUCE ||
            !operational(post) || !canOfferRelief(tick) || conflict.reliefPostId == postId
        ) return false
        conflict = conflict.copy(reliefPostId = postId).record(tick, Kind.RELIEF_REQUESTED)
        return true
    }

    fun suspendJunco(postId: Long, tick: Long): Boolean {
        if (post(postId) == null || conflict.tension < Tension.WARNING) return false
        conflict = conflict.copy(
            tension = Tension.CALM,
            coolsAt = null,
            juncoSuspendedUntil = tick + TradeConflict.QUIET_TICKS,
            raid = null,
        ).record(tick, Kind.AGREEMENT)
        return true
    }

    fun accessChanged() {
        val next = raid.accessChanged(conflict)
        if (next !== conflict) conflict = next
    }

    fun soldierAt(cell: Cell): Boolean = conflict.raid?.soldiers?.any { it.position == cell } == true

    private fun freeDepotRations(origin: Cell, owner: Long = 0): Int {
        val access = navigation.routesFrom(origin)
        return buildings.depots().sumOf { depot ->
            buildings.layout(depot.id).inside.sumOf { cell ->
                if (access.distance(cell) < 0) 0 else economy.availableUnits(cell, Resource.FOOD, owner)
            }
        }
    }

    fun vote(
        postId: Long,
        reserve: Int,
        partner: TradePartner,
        tick: Long,
        people: Collection<Colonist>,
        seed: Long,
        load: TradeLoad,
    ): TradePolitics.Vote? {
        if (people.isEmpty()) return null
        val offer = offer(postId, partner, people, tick, load)
        if (!offer.canVote || reserve !in 0..(offer.freeRations - offer.terms.rations)) return null
        val considerJuncoConcern = partner == PASO_DEL_JUNCO && conflict.tension != Tension.CALM
        val ballots = people.map { person ->
            val memory = politics.ballotMemory(person.id, tick, considerJuncoConcern)
            val hungry = if (person.hunger >= ColonySnapshot.HUNGER_CRITICAL) 1 else 0
            val foodConcern = 1 + person.generosity(seed) + person.scarcity.hungerPenalty(tick) + hungry
            val buildingInterest = person.role == Role.BUILD ||
                person.job.action == Action.WORK || person.pausedJob.action == Action.WORK
            val fearsEmbargo = offer.risksEmbargo && foodConcern > person.boldness(seed)
            TradePolitics.Ballot(person.id, foodConcern, buildingInterest, memory, fearsEmbargo)
        }
        val vote = TradePolitics.Vote(tick, reserve, ballots, partner)
        val embargo = if (vote.approved && offer.risksEmbargo) TradeEmbargo(tick) else null
        if (politics.votes.lastOrNull() != vote) politics = politics.withVote(vote)
        if (offer.embargoRelief) conflict = conflict.copy(reliefPostId = null)
        if (vote.approved) {
            if (postId !in relations.routes) relations = relations.withRoute(postId, TradeRoute(partner))
            pact = TradePact(postId, reserve = reserve, partner = partner, terms = offer.terms, embargoRelief = offer.embargoRelief)
        }
        if (embargo != null) relations = relations.copy(embargo = embargo)
        return vote
    }

    data class Cancellation(val pendingReturn: PendingReturn?)

    fun cancel(postId: Long, releaseTransfers: () -> Unit): Cancellation? {
        val pact = pact ?: return null
        if (pact.postId != postId || pact.arrivalTick != null) return null
        releaseTransfers()
        this.pact = null
        if (pact.stagedRations == 0) return Cancellation(null)
        val cell = buildings.requireSite(postId).origin
        if (economy.deliver(cell, Resource.FOOD, pact.stagedRations, 0, stackId = pact.stagedId)) {
            return Cancellation(null)
        }
        return Cancellation(PendingReturn(cell, Resource.FOOD, pact.stagedRations, id = pact.stagedId))
    }

    fun postRemoved(site: Building) {
        if (conflict.reliefPostId == site.id) conflict = conflict.copy(reliefPostId = null)
        relations = relations.withoutRoute(site.id)
        val shipment = pact ?: return
        if (shipment.postId == site.id) {
            pact = if (shipment.received) null else shipment.copy(removedPost = site.origin)
        }
    }

    fun isTradeTransfer(job: Job): Boolean = pact?.let { job.isTradeTransfer(it.postId) } == true

    fun canCarryRations(person: Colonist, job: Job): Boolean {
        val pact = checkNotNull(pact)
        return pact.arrivalTick == null && post(pact.postId)?.let(::operational) == true &&
            (job.source == null || (buildings.isDepotStorage(job.source) &&
                freeDepotRations(job.destinationCell, person.id) - pact.reserve >= job.units)) &&
            remainingTradeRations(pact, person.id) >= job.units
    }

    fun stageRations(job: Job, stackId: Long, workerId: Long) {
        pact = checkNotNull(pact).stage(job.units, stackId, workerId)
    }

    fun recordUnloading(workerId: Long, source: Cell, importedWood: Int, tick: Long) {
        if (importedWood == 0 || conflict.tension == Tension.CALM) return
        val post = buildings.buildingAt(source) ?: return
        if (relations.routes[post.id]?.partner == PASO_DEL_JUNCO &&
            activeReaction(workerId, tick)?.kind != Reaction.Kind.JUNCO_CONCERN
        ) {
            recordJuncoConcern(workerId, tick)
        }
    }

    private fun Job.isTradeTransfer(postId: Long): Boolean =
        buildingId == postId && transfers() && resource == Resource.FOOD

    private fun remainingTradeRations(pact: TradePact, personId: Long): Int =
        pact.terms.rations - pact.stagedRations - reservations.incoming(pact.postId, personId, Resource.FOOD)

    fun transferJob(person: Colonist, access: Routes): Job? {
        val pact = pact ?: return null
        if (pact.arrivalTick != null || person.cargo != 0) return null
        val post = post(pact.postId) ?: return null
        if (!operational(post)) return null
        val destination = post.origin
        if (access.distance(destination) < 0) return null
        val remaining = remainingTradeRations(pact, person.id)
        if (remaining <= 0) return null
        val requested = min(remaining, freeDepotRations(destination) - pact.reserve)
        return economy.transferJob(
            person, access::distance, destination, pact.postId, Resource.FOOD,
            requested, Economy.DEPOT_RANK + 1, buildings::isDepotStorage,
        )
    }

    fun finishDay() {
        relations = relations.copy(
            valleyInventory = relations.valleyInventory.finishDay(VALLE_DEL_SAUCE),
            juncoInventory = relations.juncoInventory.finishDay(PASO_DEL_JUNCO),
        )
    }

    fun advance(
        tick: Long,
        allocateId: () -> Long,
        returnCargo: (PendingReturn) -> Unit,
        intercept: (TradeConflict.Raid, Long) -> Boolean,
    ) {
        advanceConflict(tick, allocateId, intercept)
        advanceShipment(tick, allocateId, returnCargo)
        val embargo = activeEmbargo() ?: return
        if (tick == embargo.reopensAt) {
            val outcome = embargo.outcome ?: Outcome(tick, Response.WAITED)
            relations = relations.copy(embargo = embargo.copy(outcome = outcome, reopened = true))
        } else if (tick - embargo.startedAt >= WorldCalendar.TICKS_PER_DAY &&
            conflict.reliefPostId == null && !conflict.valleyOfferedRelief && canOfferRelief(tick)
        ) {
            val site = buildings.all.firstOrNull {
                relations.routes[it.id]?.partner == VALLE_DEL_SAUCE && post(it.id)?.let(::operational) == true
            } ?: return
            conflict = conflict.copy(reliefPostId = site.id, valleyOfferedRelief = true).record(tick, Kind.RELIEF_OFFERED)
        }
    }

    private fun advanceConflict(tick: Long, allocateId: () -> Long, intercept: (TradeConflict.Raid, Long) -> Boolean) {
        var next = conflict
        if (next.juncoSuspendedUntil == tick) next = next.copy(juncoSuspendedUntil = null)
        if (next.reliefPostId != null && !canOfferRelief(tick)) next = next.copy(reliefPostId = null)
        if (next.raid == null && next.coolsAt == tick) {
            val tension = if (next.tension == Tension.WARNING) Tension.PROTEST else Tension.CALM
            next = next.copy(tension = tension, coolsAt = if (tension == Tension.CALM) null else tick + TradeConflict.QUIET_TICKS)
        }
        next = raid.advance(next, tick, allocateId, intercept)
        if (next !== conflict) conflict = next
    }

    private fun juncoDispatched(pact: TradePact, tick: Long) {
        if (relations.embargo == null) return
        val nextTension = conflict.nextJuncoDispatchTension
        val next = conflict.copy(
            coolsAt = tick + TradeConflict.QUIET_TICKS,
            juncoDispatches = Math.incrementExact(conflict.juncoDispatches),
        )
        if (next.raid != null) {
            conflict = next.record(tick, Kind.DISPATCH_DURING_RAID)
        } else {
            conflict = when (nextTension) {
                Tension.PROTEST -> next.copy(tension = nextTension).record(tick, Kind.PROTEST)
                Tension.WARNING -> next.copy(tension = nextTension).record(tick, Kind.WARNING)
                Tension.MOBILIZED -> next.copy(tension = nextTension, raid = TradeConflict.Raid(pact.postId, tick))
                    .record(tick, Kind.MOBILIZED)
                Tension.CALM -> error("Un despacho al Junco debe elevar la tensión")
            }
        }
        for (workerId in pact.loadingCrew.sorted()) recordJuncoConcern(workerId, tick)
    }

    private fun recordJuncoConcern(workerId: Long, tick: Long) {
        politics = politics.withReaction(Reaction(tick, workerId, Reaction.Kind.JUNCO_CONCERN))
    }

    private fun advanceShipment(tick: Long, allocateId: () -> Long, returnCargo: (PendingReturn) -> Unit) {
        val pact = pact ?: return
        val terms = pact.terms
        if (pact.received || pact.stagedRations != terms.rations) return
        val post = post(pact.postId)
        val inventory = relations.inventory(pact.partner)
        val arrival = pact.arrivalTick
        if (arrival == null) {
            if (post != null && operational(post) && freeDepotRations(post.origin) >= pact.reserve) {
                this.pact = pact.dispatch(tick, allocateId())
                relations = relations.withInventory(pact.partner, inventory.dispatch(terms))
                if (pact.partner == VALLE_DEL_SAUCE) relations = relations.copy(valleyDispatched = true)
                if (pact.partner == PASO_DEL_JUNCO) juncoDispatched(pact, tick)
                politics = politics.withDeparture(TradePolitics.Departure(tick, post.origin))
            }
            return
        }
        // El socio recibe sus raciones a tiempo aunque la madera tenga que esperar en el puesto.
        if (tick == arrival) {
            relations = relations.withInventory(pact.partner, inventory.receive(terms))
            val embargo = activeEmbargo()
            if (pact.embargoRelief && embargo != null && tick < embargo.reopensAt) {
                relations = relations.copy(
                    embargo = embargo.copy(reopened = true, earlyReopenedAt = tick),
                    conflict = conflict.copy(reliefPostId = null),
                )
            }
        }
        if (tick < arrival) return
        val removedPost = pact.removedPost
        if (removedPost != null) {
            returnCargo(PendingReturn(removedPost, Resource.WOOD, terms.wood, terms.wood, pact.incomingId))
            this.pact = pact.copy(received = true, incomingId = 0)
        } else if (post != null && operational(post) &&
            economy.deliver(post.origin, Resource.WOOD, terms.wood, 0, terms.wood, pact.incomingId)
        ) {
            this.pact = pact.copy(received = true, incomingId = 0)
            val route = relations.routes.getValue(pact.postId)
            relations = relations.withRoute(pact.postId, route.withDelivery())
            val embargo = relations.embargo
            if (pact.partner == PASO_DEL_JUNCO && embargo?.awaitingResponse(tick) == true) {
                relations = relations.copy(embargo = embargo.copy(outcome = Outcome(tick, Response.JUNCO_DELIVERY)))
            }
        }
    }

    fun reactToFoodShortage(person: Colonist, tick: Long, access: Routes) {
        if (person.hunger < ColonySnapshot.HUNGER_CRITICAL + 20) return
        val departure = politics.lastDeparture ?: return
        if (tick - departure.tick > TradePolitics.HUNGER_WINDOW ||
            access.distance(departure.post) < 0
        ) return
        val kind = TradePolitics.Reaction.Kind.ANGER
        if (politics.reactions.any { it.colonistId == person.id && it.kind == kind && it.tick >= departure.tick }) {
            return
        }
        politics = politics.withReaction(TradePolitics.Reaction(tick, person.id, kind))
    }

    fun activeReaction(workerId: Long, tick: Long): Reaction? = politics.activeReaction(workerId, tick, conflict.tension)

    fun prefersOtherWork(reaction: Reaction.Kind?): Boolean =
        reaction == Reaction.Kind.ANGER || (reaction == Reaction.Kind.JUNCO_CONCERN && pact?.partner == PASO_DEL_JUNCO)

    fun reactionWeight(reaction: Reaction.Kind?, job: Job): Int = when (reaction) {
        Reaction.Kind.ANGER -> when {
            job.action == Action.HARVEST && job.buildingId == 0L -> 4
            isTradeTransfer(job) -> -3
            else -> 0
        }
        Reaction.Kind.JOY -> {
            val project = buildings[job.buildingId]
            when {
                project == null || project.complete -> 0
                job.action == Action.WORK -> 3
                job.transfers() && job.resource == Resource.WOOD -> 2
                else -> 0
            }
        }
        Reaction.Kind.JUNCO_CONCERN -> if (prefersOtherWork(reaction) && isTradeTransfer(job)) -3 else 0
        null -> 0
    }

    fun recordConstruction(personId: Long, before: Building, after: Building, tick: Long) {
        if (before.importedWood > 0 && after.importedWood == 0) {
            val reaction = TradePolitics.Reaction(tick, personId, TradePolitics.Reaction.Kind.JOY, before.type)
            politics = politics.withReaction(reaction)
        }
        val embargo = relations.embargo ?: return
        if (embargo.awaitingResponse(tick) && !before.complete && after.complete &&
            before.material() == Resource.WOOD && before.delivered > 0 && before.importedWood == 0
        ) {
            // Las obras se ejecutan antes de que el puesto reciba entregas en el mismo tick.
            val outcome = Outcome(tick, Response.LOCAL_CONSTRUCTION, before.type)
            relations = relations.copy(embargo = embargo.copy(outcome = outcome))
        }
    }
}
