package com.colonystories.economy.internal

data class ItemStack(val resource: Resource, val units: Int, val importedWood: Int = 0) {
    init {

        require(units > 0) { "Pila vacía" }
        require(importedWood in 0..units && (importedWood == 0 || resource == Resource.WOOD)) {
            "Cantidad de madera importada inválida"
        }
    }
}
