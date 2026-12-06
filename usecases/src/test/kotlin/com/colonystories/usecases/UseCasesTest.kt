package com.colonystories.usecases

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable

internal class UseCasesTest {
    @Test
    fun givenTwoFeatureOperationsWhenRegisteredAndExecutedThenEachReturnsItsOwnResult() {
        val useCases = UseCases()
        val greet: UseCases.Key<GreetingRequest?, GreetingResult?> =
            UseCases.Key<GreetingRequest?, GreetingResult?>("greet")
        val doubleAmount: UseCases.Key<AmountRequest?, AmountResult?> =
            UseCases.Key<AmountRequest?, AmountResult?>("doubleAmount")

        useCases.register<GreetingRequest?, GreetingResult?>(
            greet,
            UseCase { request: GreetingRequest? -> GreetingResult("Hello, " + request!!.name) },
        )
        useCases.register<AmountRequest?, AmountResult?>(
            doubleAmount,
            UseCase { request: AmountRequest? -> AmountResult(request!!.amount * 2) },
        )

        assertEquals(
            GreetingResult("Hello, Ada"),
            useCases.execute(greet, GreetingRequest("Ada")),
        )
        assertEquals(
            AmountResult(14),
            useCases.execute(doubleAmount, AmountRequest(7)),
        )
    }

    @Test
    fun givenADuplicateBindingWhenRegisteredThenItIsRejectedAndTheOriginalStillRuns() {
        val useCases = UseCases()
        val key = UseCases.Key<Void?, String?>("first")
        useCases.register<Void?, String?>(key, UseCase { ignored: Void? -> "original" })

        val failure =
            assertThrows<IllegalStateException>(
                IllegalStateException::class.java,
                Executable {
                    useCases.register<Void?, String?>(
                        key,
                        UseCase { ignored: Void? -> "replacement" },
                    )
                },
            )

        assertTrue(failure.message!!.contains("first"))
        assertEquals("original", useCases.execute(key, null))
    }

    @Test
    fun givenAnUnregisteredKeyWithTheSameNameWhenExecutedThenItHasNoBinding() {
        val useCases = UseCases()
        val first = UseCases.Key<Void?, String?>("same name")
        val other = UseCases.Key<Void?, Int?>("same name")
        useCases.register<Void?, String?>(first, UseCase { ignored: Void? -> "bound" })

        val failure =
            assertThrows<IllegalStateException>(
                IllegalStateException::class.java,
                Executable { useCases.execute(other, null) },
            )

        assertTrue(failure.message!!.contains("same name"))
        useCases.register<Void?, Int?>(other, UseCase { ignored: Void? -> 42 })
        assertEquals(42, useCases.execute(other, null))
        assertEquals("bound", useCases.execute(first, null))
    }

    private data class GreetingRequest(val name: String?)

    private data class GreetingResult(val message: String?)

    private data class AmountRequest(val amount: Int)

    private data class AmountResult(val amount: Int)
}
