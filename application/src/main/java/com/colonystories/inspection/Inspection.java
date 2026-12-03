package com.colonystories.inspection;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.Building;
import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.WorldState;

public final class Inspection {
    public record CellRequest(WorldState world, Cell cell, long previousPersonId, ColonySnapshot view) {}
    public record ActivityRequest(WorldState world, Colonist person) {}
    public static final UseCases.Key<CellRequest, Selection> INSPECT_CELL = new UseCases.Key<>("inspection.cell");
    public static final UseCases.Key<ActivityRequest, String> ACTIVITY = new UseCases.Key<>("inspection.activity");

    public static void register(UseCases useCases) {
        useCases.register(INSPECT_CELL, new InspectCell());
        useCases.register(ACTIVITY, input -> input.world().colony().activity(input.person()));
    }

    private Inspection() {}

    public record Selection(long personId, long buildingId, Cell cell) {}

    private static final class InspectCell implements UseCase<CellRequest, Selection> {
        @Override
        public Selection execute(CellRequest input) {
            Cell cell = input.cell();
            for (Colonist person : input.view().colonists()) {
                if (person.position().equals(cell) && person.id() != input.previousPersonId()) {
                    return new Selection(person.id(), 0, null);
                }
            }
            Building building = input.world().colony().buildingAt(cell);
            return new Selection(0, building == null ? 0 : building.id(), cell);
        }
    }
}
