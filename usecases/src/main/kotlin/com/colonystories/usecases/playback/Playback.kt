package com.colonystories.usecases.playback

/** Convierte el tiempo de una sesión en ticks según su velocidad y estado de pausa. */
class Playback {
    data class Status(val paused: Boolean, val speed: Int)

    private var paused = true
    private var speed = 1
    private var accumulator = 0f

    val status: Status get() = Status(paused, speed)

    fun togglePause() {
        paused = !paused
        accumulator = 0f
    }

    fun pause() {
        paused = true
        accumulator = 0f
    }

    fun cycleSpeed() {
        speed = if (speed == 32) 1 else speed * 2
    }

    fun ticksFor(seconds: Float): Int {
        if (paused) return 0
        accumulator += seconds * 5 * speed
        val ticks = accumulator.toInt()
        accumulator -= ticks
        return ticks
    }
}
