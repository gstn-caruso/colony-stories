package com.colonystories.desktop.game

import com.colonystories.desktop.saves.ColonySaveWriter
import com.colonystories.desktop.saves.ColonySaveWriter.Completion
import com.colonystories.desktop.saves.ColonySaveWriter.Destination
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.colonies.Colonies
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.playback.Playback
import java.nio.file.Path

/** Coordina la reproducción y el guardado de una partida y mantiene sus vistas al día. */
internal class ColonySession(
    val world: WorldState,
    private val file: Path,
    private val useCases: UseCases,
    fresh: Boolean,
) : AutoCloseable {
    data class View(
        val snapshot: WorldSnapshot,
        val economy: ReadEconomy.View,
        val calendar: WorldCalendar.Reading,
    )

    var view: View
        private set

    var dirty = fresh
        private set

    init {
        useCases.execute(Playback.START_SESSION, Unit)
        view = captureView()
    }

    private val saveWriter = ColonySaveWriter { useCases.execute(Colonies.SAVE, it) }

    fun playbackStatus(): Playback.Status = useCases.execute(Playback.STATUS, Unit)

    fun togglePause() = useCases.execute(Playback.TOGGLE_PAUSE, Unit)

    fun pause() = useCases.execute(Playback.PAUSE, Unit)

    fun cycleSpeed() = useCases.execute(Playback.CYCLE_SPEED, Unit)

    fun advance(seconds: Float): Boolean {
        val ticks = useCases.execute(Playback.ADVANCE_FRAME, Playback.Frame(world, seconds))
        if (ticks <= 0) return false
        refreshAfterChange()
        return true
    }

    fun refreshAfterChange() {
        dirty = true
        view = captureView()
    }

    fun requestSave(destination: Destination): Boolean = saveWriter.request(destination) {
        pause()
        Colonies.SaveRequest(file, useCases.execute(Colonies.SNAPSHOT, world))
    }

    fun pollSave(): Completion? {
        val completion = saveWriter.poll() ?: return null
        if (completion.failure == null) dirty = false
        return completion
    }

    private fun captureView(): View {
        val snapshot = useCases.execute(Colonies.SNAPSHOT, world)
        return View(snapshot, useCases.execute(ReadEconomy.READ, snapshot), snapshot.calendar())
    }

    override fun close() {
        saveWriter.close()
    }
}
