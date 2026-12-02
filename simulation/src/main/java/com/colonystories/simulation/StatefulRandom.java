package com.colonystories.simulation;

/** Generador SplitMix64 con estado explícito para guardar y continuar la secuencia. */
public final class StatefulRandom {
    private long state;

    public StatefulRandom(long state) {
        this.state = state;
    }

    public long state() {
        return state;
    }

    public long nextLong() {
        state += 0x9E3779B97F4A7C15L;
        long value = state;
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }

    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("El límite debe ser positivo");
        }
        long value = nextLong() >>> 1;
        long result = value % bound;
        while (value - result + (bound - 1L) < 0L) {
            value = nextLong() >>> 1;
            result = value % bound;
        }
        return (int) result;
    }
}
