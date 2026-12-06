package com.colonystories.usecases.saves

import com.colonystories.simulation.world.WorldSnapshot
import java.nio.file.Path
import java.time.Instant

/** Confirma el estado durable de una partida y ofrece el índice de recuperación. */
interface SaveRepository {
    data class SavedColony(val file: Path, val name: String, val savedAt: Instant)

    interface EditSession : AutoCloseable {
        val file: Path

        fun load(): WorldSnapshot

        fun save(snapshot: WorldSnapshot)
    }

    /** Devuelve la ruta que se usará en el primer guardado de una colonia. */
    fun newFile(directory: Path): Path

    /** Reserva la partida hasta que se cierre la sesión. */
    fun openForEditing(file: Path): EditSession

    fun save(file: Path, snapshot: WorldSnapshot) {
        openForEditing(file).use { it.save(snapshot) }
    }

    /** Lee el estado confirmado sin reservar una sesión de edición. */
    fun load(file: Path): WorldSnapshot

    fun exists(file: Path): Boolean

    fun colonies(directory: Path): List<SavedColony>
}
