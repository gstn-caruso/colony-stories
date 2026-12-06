package com.colonystories.usecases

/** Typed feature operations assembled once at application startup. */
class UseCases {
    private val bindings = mutableMapOf<Operation<*, *>, UseCase<*, *>>()

    /** A key identifies one operation by identity, with a descriptive name for diagnostics. */
    sealed class Operation<Input, Output>(private val name: String) {
        override fun toString(): String = name
    }

    /** Una consulta que deja intacto el estado de la partida. */
    class Key<Input, Output>(name: String) : Operation<Input, Output>(name)

    /** Una orden que puede modificar el estado activo o el guardado. */
    class Command<Input, Output>(name: String) : Operation<Input, Output>(name)

    fun <Input, Output> register(key: Operation<Input, Output>, useCase: UseCase<Input, Output>) {
        check(bindings.putIfAbsent(key, useCase) == null) { "Use case already registered: $key" }
    }

    fun <Input, Output> execute(key: Operation<Input, Output>, input: Input): Output {
        val binding = checkNotNull(bindings[key]) { "Use case is not registered: $key" }
        // register preserves each identity key's input/output pair in this heterogeneous map.
        @Suppress("UNCHECKED_CAST")
        return (binding as UseCase<Input, Output>).execute(input)
    }
}
