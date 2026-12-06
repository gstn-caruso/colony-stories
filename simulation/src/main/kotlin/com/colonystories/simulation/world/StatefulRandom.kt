package com.colonystories.simulation.world

/** Generador SplitMix64 con estado explícito para guardar y continuar la secuencia. */
class StatefulRandom(private var state: Long) {
    fun state(): Long {
        return state
    }

    fun nextLong(): Long {
        state += -0x61c8864680b583ebL
        var value = state
        value = (value xor (value ushr 30)) * -0x40a7b892e31b1a47L
        value = (value xor (value ushr 27)) * -0x6b2fb644ecceee15L
        return value xor (value ushr 31)
    }

    fun nextInt(bound: Int): Int {
        require(bound > 0) { "El límite debe ser positivo" }
        var value = nextLong() ushr 1
        var result = value % bound
        while (value - result + (bound - 1L) < 0L) {
            value = nextLong() ushr 1
            result = value % bound
        }
        return result.toInt()
    }
}
