package com.colonystories.economy.internal

enum class Stockpile(val label: String) {
    ANY("Todo"),
    WOOD("Madera"),
    FOOD("Comida"),
    STONE("Piedra");

    fun accepts(resource: Resource?): Boolean {
        return this == ANY ||
            (this == WOOD && resource == Resource.WOOD) ||
            (this == FOOD && resource == Resource.FOOD) ||
            (this == STONE && resource == Resource.STONE)
    }
}
