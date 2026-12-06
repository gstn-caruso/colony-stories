package com.colonystories.usecases.saves

import com.colonystories.simulation.world.WorldSnapshot
import java.nio.file.Path
import java.time.Instant

/** Confirma el estado durable de una partida y ofrece el índice de recuperación. */
interface SaveRepository {
    data class SavedColony(val file: Path, val name: String, val savedAt: Instant)

    /** Devuelve la ruta que se usará en el primer guardado de una colonia. */
    fun newFile(directory: Path): Path

    fun save(file: Path, snapshot: WorldSnapshot)

    fun load(file: Path): WorldSnapshot

    fun exists(file: Path): Boolean

    fun colonies(directory: Path): List<SavedColony>
}
