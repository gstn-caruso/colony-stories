package com.colonystories.economy;

import com.colonystories.UseCase;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.Colony;
import com.colonystories.simulation.ColonySnapshot.Stockpile;
import com.colonystories.simulation.FoodPlot;
import com.colonystories.simulation.MapSnapshot;
import com.colonystories.simulation.WorldState;
import java.util.ArrayList;
import java.util.List;

/** Area commands visit the clipped rectangle in map row order. */
public final class Designations {
    private Designations() {}

    public record Area(Cell from, Cell to, MapSnapshot map) {
        private List<Cell> cells() {
            List<Cell> cells = new ArrayList<>();
            for (int y = Math.max(0, Math.min(from.y(), to.y()));
                    y <= Math.max(from.y(), to.y()) && y < map.height(); y++) {
                for (int x = Math.max(0, Math.min(from.x(), to.x()));
                        x <= Math.max(from.x(), to.x()) && x < map.width(); x++) {
                    cells.add(new Cell(x, y));
                }
            }
            return cells;
        }
    }

    public record Effects(int trees, int bushes, int stockpiles, int plantings) {
        public boolean changed() {
            return trees > 0 || bushes > 0 || stockpiles > 0 || plantings > 0;
        }
    }

    public record MarkTrees(Area area) implements UseCase<WorldState, Effects> {
        @Override
        public Effects execute(WorldState world) {
            Colony colony = world.colony();
            int trees = 0;
            for (Cell cell : area.cells()) {
                if (colony.markTree(cell, true)) trees++;
            }
            return new Effects(trees, 0, 0, 0);
        }
    }

    public record MarkBushes(Area area) implements UseCase<WorldState, Effects> {
        @Override
        public Effects execute(WorldState world) {
            Colony colony = world.colony();
            int bushes = 0;
            for (Cell cell : area.cells()) {
                if (colony.markBush(cell, true)) bushes++;
            }
            return new Effects(0, bushes, 0, 0);
        }
    }

    public record AddStockpiles(Area area, Stockpile filter) implements UseCase<WorldState, Effects> {
        @Override
        public Effects execute(WorldState world) {
            Colony colony = world.colony();
            int stockpiles = 0;
            for (Cell cell : area.cells()) {
                if (colony.addStockpile(cell, filter)) stockpiles++;
            }
            return new Effects(0, 0, stockpiles, 0);
        }
    }

    public record Clear(Area area) implements UseCase<WorldState, Effects> {
        @Override
        public Effects execute(WorldState world) {
            Colony colony = world.colony();
            int trees = 0, bushes = 0, stockpiles = 0;
            for (Cell cell : area.cells()) {
                if (colony.markTree(cell, false)) trees++;
                if (colony.markBush(cell, false)) bushes++;
                if (colony.removeStockpile(cell)) stockpiles++;
            }
            return new Effects(trees, bushes, stockpiles, 0);
        }
    }

    public record Plant(Area area, FoodPlot.Kind kind) implements UseCase<WorldState, Effects> {
        @Override
        public Effects execute(WorldState world) {
            Colony colony = world.colony();
            int plantings = 0;
            for (Cell cell : area.cells()) {
                if (colony.plant(cell, kind)) plantings++;
            }
            return new Effects(0, 0, 0, plantings);
        }
    }

    public record RemovePlanting(Cell cell) implements UseCase<WorldState, Boolean> {
        @Override
        public Boolean execute(WorldState world) {
            return world.colony().removePlanting(cell);
        }
    }
}
