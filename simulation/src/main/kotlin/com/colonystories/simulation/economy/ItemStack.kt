package com.colonystories.simulation.economy

data class ItemStack(val resource: Resource, val units: Int, val importedWood: Int = 0, val id: Long = 0) {
    init {

        require(units in 1..Economy.STACK_LIMIT && id >= 0) { "Pila vacía" }
        require(importedWood in 0..units && (importedWood == 0 || resource == Resource.WOOD)) {
            "Cantidad de madera importada inválida"
        }
    }
}
