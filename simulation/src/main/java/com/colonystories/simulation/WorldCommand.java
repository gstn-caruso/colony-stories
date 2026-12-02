package com.colonystories.simulation;

import java.util.Objects;

/** Órdenes programadas del escenario técnico. Las designaciones jugables se aplican en Colony. */
public sealed interface WorldCommand permits WorldCommand.SetTerrain {
    record SetTerrain(int x, int y, Terrain terrain) implements WorldCommand {
        public SetTerrain {
            Objects.requireNonNull(terrain);
        }
    }
}
