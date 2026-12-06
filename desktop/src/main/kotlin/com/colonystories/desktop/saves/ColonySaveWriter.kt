package com.colonystories.desktop.saves

import com.colonystories.usecases.colonies.Colonies.SaveRequest
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Escribe en orden y conserva el último estado pendiente mientras H2 confirma el anterior. */
internal class ColonySaveWriter(private val write: (SaveRequest) -> Unit) : AutoCloseable {
    enum class Destination {
        PAUSE_MENU,
        HOME,
        QUIT,
    }

    data class Completion(val revision: Long, val destination: Destination?, val failure: Exception?)

    private data class Checkpoint(val revision: Long, val request: SaveRequest)
    private data class Pending(val checkpoint: Checkpoint, val result: Future<Exception?>)

    private val executor = Executors.newSingleThreadExecutor { task -> Thread(task, "colony-save") }
    private var pending: Pending? = null
    private var waiting: Checkpoint? = null
    private var destination: Destination? = null

    fun enqueue(revision: Long, request: SaveRequest) {
        waiting = Checkpoint(revision, request)
        submitNext()
    }

    fun request(destination: Destination, revision: Long, capture: () -> SaveRequest): Boolean {
        if (this.destination != null) {
            if (destination == Destination.QUIT) this.destination = destination
            return false
        }
        this.destination = destination
        if (pending?.checkpoint?.revision != revision && waiting?.revision != revision) enqueue(revision, capture())
        return true
    }

    private fun submitNext() {
        if (pending != null) return
        val checkpoint = waiting ?: return
        waiting = null
        val result = executor.submit<Exception?> {
            try {
                write(checkpoint.request)
                null
            } catch (failure: Exception) {
                failure
            }
        }
        pending = Pending(checkpoint, result)
    }

    fun poll(): Completion? {
        val current = pending ?: return null
        if (!current.result.isDone) return null
        pending = null
        val completedDestination = if (waiting == null) destination else null
        if (completedDestination != null) destination = null
        submitNext()
        return Completion(current.checkpoint.revision, completedDestination, current.result.get())
    }

    override fun close() {
        executor.shutdown()
    }
}
