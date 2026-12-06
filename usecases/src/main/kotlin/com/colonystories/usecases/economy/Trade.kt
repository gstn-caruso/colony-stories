package com.colonystories.usecases.economy

import com.colonystories.simulation.colony.Colony
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases

object Trade {
    data class Request(val world: WorldState, val postId: Long)
    data class Proposal(val world: WorldState, val postId: Long, val reserve: Int)

    val OFFER = UseCases.Key<Request, Colony.TradeOffer>("trade.offer")
    val VOTE = UseCases.Command<Proposal, TradePolitics.Vote?>("trade.vote")
    val CANCEL = UseCases.Command<Request, Boolean>("trade.cancel")

    fun register(useCases: UseCases) {
        useCases.register(OFFER) { it.world.colony().tradeOffer(it.postId) }
        useCases.register(VOTE) { it.world.voteOnTrade(it.postId, it.reserve) }
        useCases.register(CANCEL) { it.world.colony().cancelTrade(it.postId) }
    }
}
