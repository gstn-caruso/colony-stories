package com.colonystories.desktop.game

import com.colonystories.desktop.saves.ColonySaveWriter
import com.colonystories.desktop.saves.ColonySaveWriter.Completion
import com.colonystories.desktop.saves.ColonySaveWriter.Destination
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.colonies.Colonies
import com.colonystories.usecases.colonies.Colonies.ActiveColony
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.playback.Playback
import com.colonystories.usecases.saves.AutosaveInterval

internal interface ColonyQueries {
    fun <Input, Output> query(key: UseCases.Key<Input, Output>, input: (WorldState) -> Input): Output
}

/** Ejecuta las órdenes, avanza el reloj y ofrece estados consistentes al escritor. */
internal class ColonySession(
    private val colony: ActiveColony,
    private val useCases: UseCases,
    fresh: Boolean,
    autosaveTicks: Long = AutosaveInterval.DEFAULT_TICKS,
) : AutoCloseable, ColonyQueries {
    data class View(
        val snapshot: WorldSnapshot,
        val economy: ReadEconomy.View,
        val calendar: WorldCalendar.Reading,
    )

    var view: View
        private set

    private val world = colony.world
    private val saveWriter = ColonySaveWriter { useCases.execute(Colonies.SAVE, it) }
    private val playback = Playback()
    private val autosave = AutosaveInterval(autosaveTicks)
    private var revision = 0L
    private var confirmedRevision = if (fresh) -1L else 0L
    private var requestedRevision = confirmedRevision
    val dirty: Boolean get() = confirmedRevision != revision

    init {
        view = viewOf(captureState())
        if (fresh) enqueueSave(view.snapshot)
    }

    fun playbackStatus(): Playback.Status = playback.status

    fun togglePause() = playback.togglePause()

    fun pause() = playback.pause()

    fun cycleSpeed() = playback.cycleSpeed()

    override fun <Input, Output> query(key: UseCases.Key<Input, Output>, input: (WorldState) -> Input): Output =
        useCases.execute(key, input(world))

    fun <Input, Output> order(command: UseCases.Command<Input, Output>, input: (WorldState) -> Input): Output {
        val result = useCases.execute(command, input(world))
        val next = captureState()
        if (next != view.snapshot) {
            revision++
            view = viewOf(next)
            if (playback.status.paused) enqueueSave(next)
        }
        return result
    }

    fun buildingAt(cell: Cell?, floor: Boolean) =
        if (floor) world.colony().floorAt(cell) else world.colony().buildingAt(cell)

    fun advance(seconds: Float): Boolean {
        val ticks = playback.ticksFor(seconds)
        if (ticks <= 0) return false
        var remaining = ticks.toLong()
        var state = view.snapshot
        while (remaining > 0) {
            val untilCheckpoint = autosave.untilNext(state.tick)
            val count = minOf(remaining, untilCheckpoint)
            world.advanceTicks(count)
            state = captureState()
            revision++
            if (count == untilCheckpoint) enqueueSave(state)
            remaining -= count
        }
        view = viewOf(state)
        return true
    }

    fun requestSave(destination: Destination): Boolean {
        pause()
        val accepted = saveWriter.request(destination, revision, ::saveRequest)
        if (accepted) requestedRevision = revision
        return accepted
    }

    fun pollSave(): Completion? {
        val completion = saveWriter.poll() ?: return null
        if (completion.failure == null) confirmedRevision = completion.revision
        return completion.takeIf { it.destination != null || it.revision == requestedRevision }
    }

    private fun enqueueSave(snapshot: WorldSnapshot) {
        requestedRevision = revision
        saveWriter.enqueue(revision, Colonies.SaveRequest(colony.edit, snapshot))
    }

    private fun saveRequest(): Colonies.SaveRequest = Colonies.SaveRequest(colony.edit, view.snapshot)

    private fun captureState(): WorldSnapshot = useCases.execute(Colonies.SNAPSHOT, world)

    private fun viewOf(snapshot: WorldSnapshot): View =
        View(snapshot, useCases.execute(ReadEconomy.READ, snapshot), snapshot.calendar())

    override fun close() {
        colony.use { saveWriter.close() }
    }
}
