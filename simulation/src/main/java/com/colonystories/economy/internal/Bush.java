package com.colonystories.economy.internal;

import static com.colonystories.economy.internal.Economy.STACK_LIMIT;

public record Bush(boolean marked, int units) {
    public Bush {
        if (units <= 0 || units > STACK_LIMIT) throw new IllegalArgumentException("Arbusto inválido");
    }
}
