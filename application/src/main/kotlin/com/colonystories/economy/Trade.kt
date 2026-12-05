package com.colonystories.economy

import com.colonystories.UseCases
import com.colonystories.simulation.Colony
import com.colonystories.simulation.TradePolitics
import com.colonystories.simulation.WorldState

object Trade {
    data class Request(val world: WorldState, val postId: Long)
    data class Proposal(val world: WorldState, val postId: Long, val reserve: Int)

    val OFFER = UseCases.Key<Request, Colony.TradeOffer>("trade.offer")
    val VOTE = UseCases.Key<Proposal, TradePolitics.Vote?>("trade.vote")
    val CANCEL = UseCases.Key<Request, Boolean>("trade.cancel")

    fun register(useCases: UseCases) {
        useCases.register(OFFER) { it.world.colony().tradeOffer(it.postId) }
        useCases.register(VOTE) { it.world.voteOnTrade(it.postId, it.reserve) }
        useCases.register(CANCEL) { it.world.colony().cancelTrade(it.postId) }
    }
}
