package com.colonystories.economy

import com.colonystories.UseCases
import com.colonystories.simulation.Colony
import com.colonystories.simulation.WorldState

object Trade {
    data class Request(val world: WorldState, val postId: Long)

    val OFFER = UseCases.Key<Request, Colony.TradeOffer>("trade.offer")
    val ACCEPT = UseCases.Key<Request, Boolean>("trade.accept")
    val CANCEL = UseCases.Key<Request, Boolean>("trade.cancel")

    fun register(useCases: UseCases) {
        useCases.register(OFFER) { it.world.colony().tradeOffer(it.postId) }
        useCases.register(ACCEPT) { it.world.colony().acceptTrade(it.postId) }
        useCases.register(CANCEL) { it.world.colony().cancelTrade(it.postId) }
    }
}
