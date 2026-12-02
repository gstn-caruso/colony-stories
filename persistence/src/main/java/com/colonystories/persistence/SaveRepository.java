package com.colonystories.persistence;

import com.colonystories.simulation.WorldSnapshot;
import java.nio.file.Path;

public interface SaveRepository {
    /** Guarda una copia ya capturada; file identifica el archivo real con extensión .mv.db. */
    void save(Path file, WorldSnapshot snapshot);

    WorldSnapshot load(Path file);
}
