package com.colonystories.economy.internal;

import static com.colonystories.economy.internal.Economy.CHOP_TICKS;

public record Tree(boolean marked, int progress) {
    public Tree {
        if (progress < 0 || progress >= CHOP_TICKS)
            throw new IllegalArgumentException("Tala inválida");
    }
}
