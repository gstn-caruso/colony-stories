package com.colonystories.economy.internal

data class Tree(val marked: Boolean, val progress: Int) {
    init {
        require(!(progress < 0 || progress >= Economy.CHOP_TICKS)) { "Tala inválida" }
    }
}
