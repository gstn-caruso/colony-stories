package com.colonystories.usecases

/** Typed feature operations assembled once at application startup. */
class UseCases {
    private val bindings = mutableMapOf<Key<*, *>, UseCase<*, *>>()

    /** A key identifies one operation by identity, with a descriptive name for diagnostics. */
    class Key<Input, Output>(private val name: String) {
        override fun toString(): String = name
    }

    fun <Input, Output> register(key: Key<Input, Output>, useCase: UseCase<Input, Output>) {
        check(bindings.putIfAbsent(key, useCase) == null) { "Use case already registered: $key" }
    }

    fun <Input, Output> execute(key: Key<Input, Output>, input: Input): Output {
        val binding = checkNotNull(bindings[key]) { "Use case is not registered: $key" }
        // register preserves each identity key's input/output pair in this heterogeneous map.
        @Suppress("UNCHECKED_CAST")
        return (binding as UseCase<Input, Output>).execute(input)
    }
}
