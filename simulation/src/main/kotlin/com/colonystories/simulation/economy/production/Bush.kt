package com.colonystories.simulation.economy.production

import com.colonystories.simulation.economy.Economy

data class Bush(val marked: Boolean, val units: Int) {
    init {
        require(!(units <= 0 || units > Economy.STACK_LIMIT)) { "Arbusto inválido" }
    }
}
