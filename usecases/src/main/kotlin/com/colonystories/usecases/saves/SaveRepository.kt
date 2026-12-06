package com.colonystories.usecases.saves

import com.colonystories.simulation.world.WorldSnapshot
import java.nio.file.Path
import java.time.Instant

/** Almacena instantáneas confirmadas y ofrece el índice que usa la pantalla de recuperación. */
interface SaveRepository {
    data class SavedColony(val file: Path, val name: String, val savedAt: Instant)

    /** Devuelve la ruta que se usará en el primer guardado de una colonia. */
    fun newFile(directory: Path): Path

    fun save(file: Path, snapshot: WorldSnapshot)

    fun load(file: Path): WorldSnapshot

    fun exists(file: Path): Boolean

    fun colonies(directory: Path): List<SavedColony>
}
