package com.colonystories.economy.internal;

public record Rock(boolean marked, int progress) {
    public static final int WORK = 12;
    public static final int YIELD = 6;

    public Rock {
        if (progress < 0 || progress >= WORK) throw new IllegalArgumentException("Extracción inválida");
    }
}
