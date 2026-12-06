package com.colonystories.usecases.saves

/** Alinea el autoguardado con los múltiplos del intervalo en el reloj de la partida. */
class AutosaveInterval(val ticks: Long = DEFAULT_TICKS) {
    init {
        require(ticks > 0) { "El intervalo de autoguardado debe ser positivo." }
    }

    fun untilNext(tick: Long): Long = ticks - tick % ticks

    companion object {
        const val DEFAULT_TICKS = 10L
    }
}
