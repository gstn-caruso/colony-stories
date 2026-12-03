package com.colonystories.inspection;

import com.colonystories.UseCase;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.Building;
import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.WorldState;

public final class Inspection {
    private Inspection() {}

    public record Selection(long personId, long buildingId, Cell cell) {}

    public record InspectCell(Cell cell, long previousPersonId, ColonySnapshot view)
            implements UseCase<WorldState, Selection> {
        @Override
        public Selection execute(WorldState world) {
            for (Colonist person : view.colonists()) {
                if (person.position().equals(cell) && person.id() != previousPersonId) {
                    return new Selection(person.id(), 0, null);
                }
            }
            Building building = world.colony().buildingAt(cell);
            return new Selection(0, building == null ? 0 : building.id(), cell);
        }
    }
}
