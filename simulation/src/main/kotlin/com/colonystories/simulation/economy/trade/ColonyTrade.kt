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
import com.colonystories.simulation.economy.trade.TradeEmbargo.Outcome
import com.colonystories.simulation.economy.trade.TradeEmbargo.Response
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.ColonyNavigation
import com.colonystories.simulation.navigation.Routes
import kotlin.math.min

/** Administra el pacto comercial, la preparación y llegada del envío, y las reacciones que provoca. */
internal class ColonyTrade(
    state: ColonySnapshot,
    private val buildings: ColonyBuildings,
    private val economy: Economy,
    private val navigation: ColonyNavigation,
    private val reservations: WorkReservations,
) {
    var pact = state.tradePact
        private set
    var politics = state.tradePolitics
        private set
    var relations = state.tradeRelations
        private set

    fun offer(postId: Long, partner: TradePartner, people: Collection<Colonist>): TradeOffer {
        val post = buildings[postId]
        val pact = pact
        val inventory = relations.inventory(partner)
        val embargo = relations.embargo?.takeUnless { it.reopened }
        val risksEmbargo = partner == PASO_DEL_JUNCO && relations.valleyDispatched && relations.embargo == null
        if (post == null || post.type != BuildingType.TRADE_POST || !post.complete ||
            buildings.isDismantling(post) || !navigation.passable(post.origin)
        ) return TradeOffer(partner, 0, pact, false, inventory, embargo, risksEmbargo)

        val free = freeDepotRations(post.origin)
        val canVote = free >= partner.terms.rations && (pact == null || pact.received) &&
            (partner != VALLE_DEL_SAUCE || embargo == null) &&
            inventory.hasWoodFor(partner.terms) && inventory.hasRoomFor(partner.terms) &&
            people.any { navigation.routesFrom(it.position).distance(post.origin) >= 0 }
        return TradeOffer(partner, free, pact, canVote, inventory, embargo, risksEmbargo)
    }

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
    ): TradePolitics.Vote? {
        val offer = offer(postId, partner, people)
        if (!offer.canVote || reserve !in 0..(offer.freeRations - partner.terms.rations)) return null
        val ballots = people.map { person ->
            val memory = politics.lastReaction(person.id)
                ?.takeIf { tick - it.tick < TradePolitics.REACTION_MEMORY }?.kind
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
        if (vote.approved) pact = TradePact(postId, reserve = reserve, partner = partner)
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

    fun postRemoved(postId: Long) {
        if (pact?.postId == postId) pact = null
    }

    fun isTradeTransfer(job: Job): Boolean = pact?.let { job.isTradeTransfer(it.postId) } == true

    fun canCarryRations(person: Colonist, job: Job): Boolean {
        val pact = checkNotNull(pact)
        return pact.arrivalTick == null &&
            (job.source == null || (buildings.isDepotStorage(job.source) &&
                freeDepotRations(job.destinationCell, person.id) - pact.reserve >= job.units)) &&
            remainingTradeRations(pact, person.id) >= job.units
    }

    fun stageRations(job: Job, stackId: Long) {
        pact = checkNotNull(pact).stage(job.units, stackId)
    }

    private fun Job.isTradeTransfer(postId: Long): Boolean =
        buildingId == postId && transfers() && resource == Resource.FOOD

    private fun remainingTradeRations(pact: TradePact, personId: Long): Int =
        pact.terms.rations - pact.stagedRations - reservations.incoming(pact.postId, personId, Resource.FOOD)

    fun transferJob(person: Colonist, access: Routes): Job? {
        val pact = pact ?: return null
        if (pact.arrivalTick != null || person.cargo != 0) return null
        val destination = buildings.requireSite(pact.postId).origin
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

    fun advance(tick: Long, allocateStackId: () -> Long) {
        advanceShipment(tick, allocateStackId)
        val embargo = relations.embargo ?: return
        if (!embargo.reopened && tick == embargo.reopensAt) {
            val outcome = embargo.outcome ?: Outcome(tick, Response.WAITED)
            relations = relations.copy(embargo = embargo.copy(outcome = outcome, reopened = true))
        }
    }

    private fun advanceShipment(tick: Long, allocateStackId: () -> Long) {
        val pact = pact ?: return
        val terms = pact.terms
        if (pact.received || pact.stagedRations != terms.rations) return
        val destination = buildings.requireSite(pact.postId).origin
        val inventory = relations.inventory(pact.partner)
        val arrival = pact.arrivalTick
        if (arrival == null) {
            if (navigation.passable(destination) && freeDepotRations(destination) >= pact.reserve) {
                this.pact = pact.dispatch(tick, allocateStackId())
                relations = relations.withInventory(pact.partner, inventory.dispatch(terms))
                if (pact.partner == VALLE_DEL_SAUCE) relations = relations.copy(valleyDispatched = true)
                politics = politics.withDeparture(TradePolitics.Departure(tick, destination))
            }
            return
        }
        // El socio recibe sus raciones a tiempo aunque la madera tenga que esperar en el puesto.
        if (tick == arrival) relations = relations.withInventory(pact.partner, inventory.receive(terms))
        if (tick >= arrival && navigation.passable(destination) &&
            economy.deliver(destination, Resource.WOOD, terms.wood, 0, terms.wood, pact.incomingId)
        ) {
            this.pact = pact.copy(received = true, incomingId = 0)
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

    fun reactionWeight(reaction: TradePolitics.Reaction.Kind?, job: Job): Int = when (reaction) {
        TradePolitics.Reaction.Kind.ANGER -> when {
            job.action == Action.HARVEST && job.buildingId == 0L -> 4
            isTradeTransfer(job) -> -3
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
