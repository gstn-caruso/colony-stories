package com.colonystories.persistence

import com.colonystories.simulation.WorldSnapshot
import java.nio.file.Path

interface SaveRepository {
    /** Guarda una copia ya capturada. [file] identifica el archivo real con extensión .mv.db. */
    fun save(file: Path, snapshot: WorldSnapshot)

    fun load(file: Path): WorldSnapshot
}
