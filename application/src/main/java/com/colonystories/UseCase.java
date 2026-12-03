package com.colonystories;

@FunctionalInterface
public interface UseCase<Input, Output> {
    Output execute(Input input);
}
