package com.colonystories.simulation.economy.trade

data class TradeRestriction(val reason: Reason, val endsAt: Long) {
    enum class Reason { VALLEY_EMBARGO, WITHDRAWAL_AGREEMENT }
}

enum class TradeVoteBlocker {
    RESTRICTION,
    POST_UNAVAILABLE,
    POST_DISMANTLING,
    POST_DAMAGED,
    POST_UNREACHABLE,
    DIFFERENT_PARTNER,
    ACTIVE_SHIPMENT,
    LOAD_LOCKED,
    WOOD_STACK_LIMIT,
    NEIGHBOR_WOOD,
    NEIGHBOR_RATION_SPACE,
    DEPOT_RATIONS,
}
