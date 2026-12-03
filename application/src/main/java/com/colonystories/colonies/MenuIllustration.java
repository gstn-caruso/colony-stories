package com.colonystories.colonies;

import com.colonystories.UseCase;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.simulation.*;
import com.colonystories.simulation.ColonySnapshot.*;
import static com.colonystories.simulation.ColonySnapshot.FULL_CONDITION;
import java.util.List;
import java.util.Map;

final class MenuIllustration implements UseCase<Void, WorldSnapshot> {
    @Override
    public WorldSnapshot execute(Void ignored) {
        WorldSnapshot base = WorldState.newColony("Bosque", 113).snapshot();
        var cabin =
                new Building(
                        3, BuildingType.CABIN, new Cell(35, 32), 0, true, 0, 0, FULL_CONDITION);
        var depot =
                new Building(
                        4, BuildingType.DEPOT, new Cell(39, 27), 1, true, 0, 0, FULL_CONDITION);
        var trees = new java.util.TreeMap<>(base.colony().trees());
        for (Building b : List.of(cabin, depot)) {
            for (Cell c : b.layout().footprint()) trees.remove(c);
        }
        var people =
                List.of(
                        new Colonist(1, "Alba", new Cell(35, 30), Role.FREE, 0, Job.IDLE),
                        new Colonist(2, "Bruno", new Cell(39, 32), Role.HAUL, 3, Job.IDLE));
        var colony =
                new ColonySnapshot(
                        trees,
                        Map.of(),
                        Map.of(new Cell(40, 29), new ItemStack(Resource.WOOD, 7),
                                new Cell(41, 29), new ItemStack(Resource.WOOD, 4)),
                        Map.of(),
                        List.of(cabin, depot),
                        people);
        return new WorldSnapshot(
                base.name(),
                0,
                5,
                base.generationSeed(),
                base.randomState(),
                1,
                base.map(),
                List.of(),
                colony);
    }
}
