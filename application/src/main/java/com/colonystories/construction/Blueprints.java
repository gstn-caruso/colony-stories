package com.colonystories.construction;

import com.colonystories.UseCase;
import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.Colony;
import com.colonystories.simulation.WorldState;

public final class Blueprints {
    private Blueprints() {}

    public record Preview(BuildingType type, Cell origin, int rotation)
            implements UseCase<WorldState, Colony.Placement> {
        @Override
        public Colony.Placement execute(WorldState world) {
            return world.colony().preview(type, origin, rotation);
        }
    }

    public record Place(BuildingType type, Cell origin, int rotation)
            implements UseCase<WorldState, Long> {
        @Override
        public Long execute(WorldState world) {
            return world.colony().place(type, origin, rotation);
        }
    }

    public record Cancel(long buildingId) implements UseCase<WorldState, Boolean> {
        @Override
        public Boolean execute(WorldState world) {
            return world.colony().cancel(buildingId);
        }
    }
}
