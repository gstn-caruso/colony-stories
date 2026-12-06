package com.colonystories.simulation.economy.production

data class Rock(val marked: Boolean, val progress: Int) {
    init {
        require(!(progress < 0 || progress >= 10_000)) { "Extracción inválida" }
    }

    companion object {
        const val WORK: Int = 12
        const val YIELD: Int = 6
    }
}
