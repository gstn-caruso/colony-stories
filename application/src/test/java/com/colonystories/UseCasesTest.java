package com.colonystories;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class UseCasesTest {
    @Test
    void givenTwoFeatureOperationsWhenRegisteredAndExecutedThenEachReturnsItsOwnResult() {
        var useCases = new UseCases();
        var greet = new UseCases.Key<GreetingRequest, GreetingResult>("greet");
        var doubleAmount = new UseCases.Key<AmountRequest, AmountResult>("doubleAmount");

        useCases.register(greet, request -> new GreetingResult("Hello, " + request.name()));
        useCases.register(doubleAmount, request -> new AmountResult(request.amount() * 2));

        assertEquals(new GreetingResult("Hello, Ada"), useCases.execute(greet, new GreetingRequest("Ada")));
        assertEquals(new AmountResult(14), useCases.execute(doubleAmount, new AmountRequest(7)));
    }

    @Test
    void givenADuplicateBindingWhenRegisteredThenItIsRejectedAndTheOriginalStillRuns() {
        var useCases = new UseCases();
        var key = new UseCases.Key<Void, String>("first");
        useCases.register(key, ignored -> "original");

        var failure = assertThrows(IllegalStateException.class,
                () -> useCases.register(key, ignored -> "replacement"));

        assertTrue(failure.getMessage().contains("first"));
        assertEquals("original", useCases.execute(key, null));
    }

    @Test
    void givenAnUnregisteredKeyWithTheSameNameWhenExecutedThenItHasNoBinding() {
        var useCases = new UseCases();
        var first = new UseCases.Key<Void, String>("same name");
        var other = new UseCases.Key<Void, Integer>("same name");
        useCases.register(first, ignored -> "bound");

        var failure = assertThrows(IllegalStateException.class, () -> useCases.execute(other, null));

        assertTrue(failure.getMessage().contains("same name"));
        useCases.register(other, ignored -> 42);
        assertEquals(42, useCases.execute(other, null));
        assertEquals("bound", useCases.execute(first, null));
    }

    private record GreetingRequest(String name) {}
    private record GreetingResult(String message) {}
    private record AmountRequest(int amount) {}
    private record AmountResult(int amount) {}
}
