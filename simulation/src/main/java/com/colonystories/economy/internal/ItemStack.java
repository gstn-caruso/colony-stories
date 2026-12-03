package com.colonystories.economy.internal;

import java.util.Objects;

public record ItemStack(Resource resource, int units) {
    public ItemStack {
        Objects.requireNonNull(resource);
        if (units <= 0) throw new IllegalArgumentException("Pila vacía");
    }
}
