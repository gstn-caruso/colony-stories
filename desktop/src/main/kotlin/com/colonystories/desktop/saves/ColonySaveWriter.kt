package com.colonystories.desktop.saves

import com.colonystories.usecases.colonies.Colonies.SaveRequest
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Requests and results belong to the game thread. The worker receives only a captured snapshot. */
internal class ColonySaveWriter(private val write: (SaveRequest) -> Unit) : AutoCloseable {
    enum class Destination {
        PAUSE_MENU,
        HOME,
        QUIT,
    }

    data class Completion(val destination: Destination, val failure: Exception?)

    private class Pending(val result: Future<Exception?>, var destination: Destination)

    private val executor = Executors.newSingleThreadExecutor { task -> Thread(task, "colony-save") }
    private var pending: Pending? = null

    fun request(destination: Destination, capture: () -> SaveRequest): Boolean {
        val current = pending
        if (current != null) {
            if (destination == Destination.QUIT) current.destination = destination
            return false
        }

        val request = capture()
        val result = executor.submit<Exception?> {
            try {
                write(request)
                null
            } catch (failure: Exception) {
                failure
            }
        }
        pending = Pending(result, destination)
        return true
    }

    fun poll(): Completion? {
        val current = pending ?: return null
        if (!current.result.isDone) return null
        pending = null
        return Completion(current.destination, current.result.get())
    }

    override fun close() {
        executor.shutdown()
    }
}
