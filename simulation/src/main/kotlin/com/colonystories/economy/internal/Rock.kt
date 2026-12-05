package com.colonystories.economy.internal

data class Rock(val marked: Boolean, val progress: Int) {
    init {
        require(!(progress < 0 || progress >= WORK)) { "Extracción inválida" }
    }

    companion object {
        const val WORK: Int = 12
        const val YIELD: Int = 6
    }
}
