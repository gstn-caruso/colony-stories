package com.colonystories.economy;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.Colony;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.simulation.MapSnapshot;
import com.colonystories.simulation.WorldState;
import java.util.ArrayList;
import java.util.List;

/** Area commands visit the clipped rectangle in map row order. */
public final class Designations {
    private Designations() {}

    public enum StockFilter {
        ANY("Todo"), WOOD("Madera"), FOOD("Comida"), STONE("Piedra");
        public final String label;
        StockFilter(String label) { this.label = label; }
    }

    public enum Crop {
        VEGETABLE("Huerta de lechuga"), ORCHARD("Manzano injertado");
        public final String label;
        Crop(String label) { this.label = label; }
    }

    public record AreaRequest(WorldState world, Area area) {}
    public record StockRequest(WorldState world, Area area, StockFilter filter) {}
    public record PlantRequest(WorldState world, Area area, Crop crop) {}
    public record Removal(WorldState world, Cell cell) {}
    public static final UseCases.Key<AreaRequest, Effects> MARK_TREES = new UseCases.Key<>("economy.markTrees");
    public static final UseCases.Key<AreaRequest, Effects> MARK_BUSHES = new UseCases.Key<>("economy.markBushes");
    public static final UseCases.Key<AreaRequest, Effects> MARK_ROCKS = new UseCases.Key<>("economy.markRocks");
    public static final UseCases.Key<StockRequest, Effects> ADD_STOCKPILES = new UseCases.Key<>("economy.addStockpiles");
    public static final UseCases.Key<AreaRequest, Effects> CLEAR = new UseCases.Key<>("economy.clear");
    public static final UseCases.Key<PlantRequest, Effects> PLANT = new UseCases.Key<>("economy.plant");
    public static final UseCases.Key<Removal, Boolean> REMOVE_PLANTING = new UseCases.Key<>("economy.removePlanting");

    public static void register(UseCases useCases) {
        useCases.register(MARK_TREES, new MarkTrees());
        useCases.register(MARK_BUSHES, new MarkBushes());
        useCases.register(MARK_ROCKS, input -> {
            int rocks = 0;
            for (Cell cell : input.area().cells()) {
                if (input.world().colony().markRock(cell, true)) rocks++;
            }
            return new Effects(0, 0, 0, 0, rocks);
        });
        useCases.register(ADD_STOCKPILES, new AddStockpiles());
        useCases.register(CLEAR, new Clear());
        useCases.register(PLANT, new Plant());
        useCases.register(REMOVE_PLANTING, new RemovePlanting());
    }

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

    public record Effects(int trees, int bushes, int stockpiles, int plantings, int rocks) {
        public Effects(int trees, int bushes, int stockpiles, int plantings) {
            this(trees, bushes, stockpiles, plantings, 0);
        }

        public boolean changed() {
            return trees > 0 || bushes > 0 || stockpiles > 0 || plantings > 0 || rocks > 0;
        }
    }

    private static final class MarkTrees implements UseCase<AreaRequest, Effects> {
        @Override
        public Effects execute(AreaRequest input) {
            Colony colony = input.world().colony();
            int trees = 0;
            for (Cell cell : input.area().cells()) {
                if (colony.markTree(cell, true)) trees++;
            }
            return new Effects(trees, 0, 0, 0);
        }
    }

    private static final class MarkBushes implements UseCase<AreaRequest, Effects> {
        @Override
        public Effects execute(AreaRequest input) {
            Colony colony = input.world().colony();
            int bushes = 0;
            for (Cell cell : input.area().cells()) {
                if (colony.markBush(cell, true)) bushes++;
            }
            return new Effects(0, bushes, 0, 0);
        }
    }

    private static final class AddStockpiles implements UseCase<StockRequest, Effects> {
        @Override
        public Effects execute(StockRequest input) {
            Colony colony = input.world().colony();
            Stockpile filter = switch (input.filter()) {
                case ANY -> Stockpile.ANY;
                case WOOD -> Stockpile.WOOD;
                case FOOD -> Stockpile.FOOD;
                case STONE -> Stockpile.STONE;
            };
            int stockpiles = 0;
            for (Cell cell : input.area().cells()) {
                if (colony.addStockpile(cell, filter)) stockpiles++;
            }
            return new Effects(0, 0, stockpiles, 0);
        }
    }

    private static final class Clear implements UseCase<AreaRequest, Effects> {
        @Override
        public Effects execute(AreaRequest input) {
            Colony colony = input.world().colony();
            int trees = 0, bushes = 0, stockpiles = 0, rocks = 0;
            for (Cell cell : input.area().cells()) {
                if (colony.markTree(cell, false)) trees++;
                if (colony.markBush(cell, false)) bushes++;
                if (colony.markRock(cell, false)) rocks++;
                if (colony.removeStockpile(cell)) stockpiles++;
            }
            return new Effects(trees, bushes, stockpiles, 0, rocks);
        }
    }

    private static final class Plant implements UseCase<PlantRequest, Effects> {
        @Override
        public Effects execute(PlantRequest input) {
            Colony colony = input.world().colony();
            FoodPlot.Kind kind = switch (input.crop()) {
                case VEGETABLE -> FoodPlot.Kind.VEGETABLE;
                case ORCHARD -> FoodPlot.Kind.ORCHARD;
            };
            int plantings = 0;
            for (Cell cell : input.area().cells()) {
                if (colony.plant(cell, kind)) plantings++;
            }
            return new Effects(0, 0, 0, plantings);
        }
    }

    private static final class RemovePlanting implements UseCase<Removal, Boolean> {
        @Override
        public Boolean execute(Removal input) {
            return input.world().colony().removePlanting(input.cell());
        }
    }
}
