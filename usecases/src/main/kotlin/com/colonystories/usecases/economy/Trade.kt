package com.colonystories.usecases.economy

import com.colonystories.simulation.colony.Colony
import com.colonystories.simulation.economy.trade.TradeLoad
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases

object Trade {
    data class Request(
        val world: WorldState,
        val postId: Long,
        val partner: TradePartner = TradePartner.VALLE_DEL_SAUCE,
        val load: TradeLoad = TradeLoad.STANDARD,
    )
    data class Proposal(
        val world: WorldState,
        val postId: Long,
        val reserve: Int,
        val partner: TradePartner = TradePartner.VALLE_DEL_SAUCE,
        val load: TradeLoad = TradeLoad.STANDARD,
    )

    val OFFER = UseCases.Key<Request, Colony.TradeOffer>("trade.offer")
    val VOTE = UseCases.Command<Proposal, TradePolitics.Vote?>("trade.vote")
    val ASSIGN_ROUTE = UseCases.Command<Request, Boolean>("trade.assignRoute")
    val CANCEL = UseCases.Command<Request, Boolean>("trade.cancel")
    val NEGOTIATE = UseCases.Command<Request, Boolean>("trade.negotiate")
    val SUSPEND_JUNCO = UseCases.Command<Request, Boolean>("trade.suspendJunco")

    fun register(useCases: UseCases) {
        useCases.register(OFFER) { it.world.colony().tradeOffer(it.postId, it.partner, it.load) }
        useCases.register(VOTE) { it.world.voteOnTrade(it.postId, it.reserve, it.partner, it.load) }
        useCases.register(ASSIGN_ROUTE) { it.world.colony().assignTradeRoute(it.postId, it.partner) }
        useCases.register(CANCEL) { it.world.colony().cancelTrade(it.postId) }
        useCases.register(NEGOTIATE) { it.world.colony().negotiateTrade(it.postId) }
        useCases.register(SUSPEND_JUNCO) { it.world.colony().suspendJuncoTrade(it.postId) }
    }
}
