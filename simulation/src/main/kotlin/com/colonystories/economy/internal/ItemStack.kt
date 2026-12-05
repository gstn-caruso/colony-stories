package com.colonystories.economy.internal

data class ItemStack(val resource: Resource, val units: Int) {
    init {

        require(units > 0) { "Pila vacía" }
    }
}
