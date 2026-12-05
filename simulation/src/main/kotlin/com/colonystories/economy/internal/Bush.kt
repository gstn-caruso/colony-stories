package com.colonystories.economy.internal

data class Bush(val marked: Boolean, val units: Int) {
    init {
        require(!(units <= 0 || units > Economy.STACK_LIMIT)) { "Arbusto inválido" }
    }
}
