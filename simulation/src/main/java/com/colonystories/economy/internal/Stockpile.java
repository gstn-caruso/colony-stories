package com.colonystories.economy.internal;


public enum Stockpile {
    ANY("Todo"), WOOD("Madera"), FOOD("Comida"), STONE("Piedra");

    public final String label;

    Stockpile(String label) {
        this.label = label;
    }

    public boolean accepts(Resource resource) {
        return this == ANY || (this == WOOD && resource == Resource.WOOD)
                || (this == FOOD && resource == Resource.FOOD) || (this == STONE && resource == Resource.STONE);
    }
}
