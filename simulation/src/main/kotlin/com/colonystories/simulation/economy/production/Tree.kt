package com.colonystories.simulation.economy.production

data class Tree(val marked: Boolean, val progress: Int) {
    init {
        require(!(progress < 0 || progress >= 10_000)) { "Tala inválida" }
    }
}
