package com.colonystories.usecases.playback

import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases

/** Session playback state shared by pause, speed and frame commands. */
class Playback private constructor() {
    data class Frame(val world: WorldState, val seconds: Float)

    data class Status(val paused: Boolean, val speed: Int)

    private var paused = false
    private var speed = 1
    private var accumulator = 0f

    private fun advance(frame: Frame): Int {
        if (paused) return 0
        accumulator += frame.seconds * 5 * speed
        val ticks = accumulator.toInt()
        if (ticks > 0) {
            frame.world.advanceTicks(ticks.toLong())
            accumulator -= ticks
        }
        return ticks
    }

    companion object {
        val START_SESSION = UseCases.Key<Unit, Unit>("playback.startSession")
        val TOGGLE_PAUSE = UseCases.Key<Unit, Unit>("playback.togglePause")
        val PAUSE = UseCases.Key<Unit, Unit>("playback.pause")
        val CYCLE_SPEED = UseCases.Key<Unit, Unit>("playback.cycleSpeed")
        val ADVANCE_FRAME = UseCases.Key<Frame, Int>("playback.advanceFrame")
        val STATUS = UseCases.Key<Unit, Status>("playback.status")

        fun register(useCases: UseCases) {
            val playback = Playback()
            useCases.register(START_SESSION) {
                playback.paused = true
                playback.speed = 1
                playback.accumulator = 0f
            }
            useCases.register(TOGGLE_PAUSE) {
                playback.paused = !playback.paused
                playback.accumulator = 0f
            }
            useCases.register(PAUSE) {
                playback.paused = true
                playback.accumulator = 0f
            }
            useCases.register(CYCLE_SPEED) {
                playback.speed = if (playback.speed == 32) 1 else playback.speed * 2
            }
            useCases.register(ADVANCE_FRAME, playback::advance)
            useCases.register(STATUS) { Status(playback.paused, playback.speed) }
        }
    }
}
