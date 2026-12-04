package com.colonystories.economy.internal;


public enum Resource {
    WOOD("madera"), FOOD("comida"), STONE("piedra");

    public final String label;

    Resource(String label) {
        this.label = label;
    }
}
