package com.colonystories

fun interface UseCase<in Input, out Output> {
    fun execute(input: Input): Output
}
