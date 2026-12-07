package com.colonystories.simulation.economy.trade

import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.trade.TradeConflict.Tension
import com.colonystories.simulation.economy.trade.TradePolitics.Reaction.Kind
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.world.WorldCalendar
import java.util.List.copyOf as immutableList

@ConsistentCopyVisibility
data class TradePolitics private constructor(
    val votes: List<Vote>,
    val reactions: List<Reaction>,
    val lastDeparture: Departure?,
) {
    data class Departure(val tick: Long, val post: Cell) {
        init {
            require(tick > 0) { "Salida comercial inválida" }
        }
    }

    data class Ballot(
        val colonistId: Long,
        val foodConcern: Int,
        val buildingInterest: Boolean,
        val memory: Reaction.Kind?,
        val fearsEmbargo: Boolean = false,
    ) {
        init {
            require(colonistId > 0 && foodConcern in 1..8) { "Postura comercial inválida" }
        }

        val minimumReserve: Int
            get() {
                val work = if (buildingInterest) 2 else 0
                val risk = if (fearsEmbargo) 2 else 0
                return (foodConcern + risk - work + (memory?.reserveChange ?: 0)).coerceAtLeast(0)
            }
    }

    @ConsistentCopyVisibility
    data class Vote private constructor(
        val tick: Long,
        val reserve: Int,
        val ballots: List<Ballot>,
        val partner: TradePartner,
    ) {
        val support: Int get() = ballots.count { reserve >= it.minimumReserve }
        val approved: Boolean get() = support > ballots.size / 2

        init {
            require(tick >= 0 && reserve >= 0 && ballots.isNotEmpty() &&
                ballots.map(Ballot::colonistId).distinct().size == ballots.size &&
                (partner == TradePartner.PASO_DEL_JUNCO || ballots.none(Ballot::fearsEmbargo))
            ) { "Votación comercial inválida" }
        }

        companion object {
            operator fun invoke(tick: Long, reserve: Int, ballots: List<Ballot>, partner: TradePartner): Vote =
                Vote(tick, reserve, immutableList(ballots), partner)
        }
    }

    data class Reaction(
        val tick: Long,
        val colonistId: Long,
        val kind: Kind,
        val building: BuildingType? = null,
    ) {
        enum class Kind(val label: String, val reserveChange: Int, val workMotive: String) {
            ANGER("Enojo", 2, "Prefiere reponer comida y evita cargar otro envío si puede."),
            JOY("Alegría", -2, "Prefiere avanzar otras construcciones y llevarles madera."),
            JUNCO_CONCERN("Preocupación", 2, "Pide más reserva para otro envío al Junco y prefiere otras tareas a cargarlo."),
        }

        init {
            require(tick > 0 && colonistId > 0 && (kind == Kind.JOY) == (building != null)) {
                "Reacción comercial inválida"
            }
        }
    }

    fun lastReaction(colonistId: Long): Reaction? =
        reactions.lastOrNull { it.colonistId == colonistId }

    fun activeReaction(colonistId: Long, tick: Long, tension: Tension): Reaction? {
        if (tension != Tension.CALM) {
            juncoConcern(colonistId, tick)?.let { return it }
        }
        return lastReaction(colonistId, forJunco = false)?.takeIf { tick - it.tick < BEHAVIOR_DURATION }
    }

    internal fun ballotMemory(colonistId: Long, tick: Long, considerJuncoConcern: Boolean): Kind? {
        if (considerJuncoConcern) {
            juncoConcern(colonistId, tick)?.let { return it.kind }
        }
        return lastReaction(colonistId, forJunco = false)?.takeIf { tick - it.tick < REACTION_MEMORY }?.kind
    }

    private fun lastReaction(colonistId: Long, forJunco: Boolean): Reaction? =
        reactions.lastOrNull { it.colonistId == colonistId && (it.kind == Kind.JUNCO_CONCERN) == forJunco }

    private fun juncoConcern(colonistId: Long, tick: Long): Reaction? =
        lastReaction(colonistId, forJunco = true)?.takeIf { tick - it.tick < REACTION_MEMORY }

    internal fun withVote(vote: Vote): TradePolitics =
        copy(votes = immutableList(votes.takeLast(VOTE_LIMIT - 1) + vote))

    internal fun withReaction(reaction: Reaction): TradePolitics =
        copy(reactions = immutableList(reactions.takeLast(REACTION_LIMIT - 1) + reaction))

    internal fun withDeparture(departure: Departure): TradePolitics = copy(lastDeparture = departure)

    internal fun validate(colonistIds: Set<Long>, tick: Long, map: MapSnapshot) {
        require(votes.all { vote ->
            vote.tick <= tick && vote.ballots.all { it.colonistId in colonistIds }
        } && reactions.all { it.tick <= tick && it.colonistId in colonistIds }) {
            "Historial de comercio inválido"
        }
        require(lastDeparture == null || (lastDeparture.tick <= tick &&
            map.contains(lastDeparture.post.x, lastDeparture.post.y))
        ) { "Salida comercial fuera de la partida" }
    }

    init {
        require(votes.size <= VOTE_LIMIT && reactions.size <= REACTION_LIMIT &&
            votes.zipWithNext().all { (first, next) -> first.tick <= next.tick } &&
            reactions.zipWithNext().all { (first, next) -> first.tick <= next.tick }
        ) { "Historial de comercio fuera de orden o de tamaño" }
    }

    companion object {
        private const val VOTE_LIMIT = 8
        private const val REACTION_LIMIT = 128
        internal const val BEHAVIOR_DURATION = 3L * WorldCalendar.TICKS_PER_DAY
        internal const val REACTION_MEMORY = 12L * WorldCalendar.TICKS_PER_DAY
        internal const val HUNGER_WINDOW = 3L * WorldCalendar.TICKS_PER_DAY
        val EMPTY = TradePolitics(emptyList(), emptyList(), null)

        operator fun invoke(votes: List<Vote>, reactions: List<Reaction>, departure: Departure?): TradePolitics =
            TradePolitics(immutableList(votes), immutableList(reactions), departure)
    }
}
