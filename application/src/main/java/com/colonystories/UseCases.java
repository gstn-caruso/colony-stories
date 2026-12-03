package com.colonystories;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

/** Typed feature operations assembled once at application startup. */
public final class UseCases {
    private final Map<Key<?, ?>, UseCase<?, ?>> bindings = new IdentityHashMap<>();

    /** Keys intentionally use identity: their name describes diagnostics, not equality. */
    public static final class Key<Input, Output> {
        private final String name;

        public Key(String name) {
            this.name = Objects.requireNonNull(name, "Use case name");
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public <Input, Output> void register(Key<Input, Output> key, UseCase<Input, Output> useCase) {
        Objects.requireNonNull(key, "Use case key");
        Objects.requireNonNull(useCase, "Use case binding");
        if (bindings.putIfAbsent(key, useCase) != null) {
            throw new IllegalStateException("Use case already registered: " + key);
        }
    }

    public <Input, Output> Output execute(Key<Input, Output> key, Input input) {
        Objects.requireNonNull(key, "Use case key");
        UseCase<?, ?> binding = bindings.get(key);
        if (binding == null) throw new IllegalStateException("Use case is not registered: " + key);
        // register preserves each identity key's input/output pair in this heterogeneous map.
        @SuppressWarnings("unchecked")
        UseCase<Input, Output> useCase = (UseCase<Input, Output>) binding;
        return useCase.execute(input);
    }
}
