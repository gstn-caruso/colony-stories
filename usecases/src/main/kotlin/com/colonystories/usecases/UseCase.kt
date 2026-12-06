package com.colonystories.usecases

fun interface UseCase<in Input, out Output> {
    fun execute(input: Input): Output
}
