package com.colonystories.economy;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.economy.internal.Economy;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.Resource;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.WorldCalendar.Season;
import com.colonystories.simulation.WorldSnapshot;
import com.colonystories.simulation.WorldState;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Read-only economic contracts built from the session's already captured snapshot. */
public final class ReadEconomy implements UseCase<WorldSnapshot, ReadEconomy.View> {
    public static final UseCases.Key<WorldSnapshot, View> READ = new UseCases.Key<>("economy.read");
    public static final UseCases.Key<PastureRequest, Boolean> HAS_PASTURE = new UseCases.Key<>("economy.hasPasture");
    public static final UseCases.Key<RockRequest, String> ROCK_BLOCKAGE = new UseCases.Key<>("economy.rockBlockage");

    public record PastureRequest(WorldState world, Cell nest) {}
    public record RockRequest(WorldState world, Cell cell) {}

    public static void register(UseCases useCases) {
        useCases.register(READ, new ReadEconomy());
        useCases.register(HAS_PASTURE, input -> input.world().colony().coopHasPasture(input.nest()));
        useCases.register(ROCK_BLOCKAGE, input -> input.world().colony().rockBlockage(input.cell()));
    }

    public enum Goods {
        WOOD("madera"), FOOD("comida"), STONE("piedra");
        public final String label;
        Goods(String label) { this.label = label; }
    }

    public enum PlotKind {
        VEGETABLE("Huerta de lechuga"), ORCHARD("Manzano injertado"), COOP("Gallinero");
        public final String label;
        PlotKind(String label) { this.label = label; }
    }

    public record Tree(boolean marked, int progress) {}
    public record Bush(boolean marked, int units) {}
    public record Rock(boolean marked, int progress) {}
    public record Pile(Goods resource, int units) {}
    public record Plot(PlotKind kind, int units, int moisturePercent, String status) {}
    public record Cargo(Goods resource, int units) {}

    @Override
    public View execute(WorldSnapshot snapshot) {
        return new View(snapshot.colony(), snapshot.calendar().day().season());
    }

    private static Goods goods(Resource resource) {
        if (resource == null) return null;
        return switch (resource) {
            case WOOD -> Goods.WOOD;
            case FOOD -> Goods.FOOD;
            case STONE -> Goods.STONE;
        };
    }

    public static final class View {
        private final ColonySnapshot snapshot;
        private final Season season;
        private final int wood, food, stone, carried;
        private final Map<Long, Cargo> cargo;

        private View(ColonySnapshot snapshot, Season season) {
            this.snapshot = snapshot;
            this.season = season;
            wood = snapshot.piles().values().stream()
                    .filter(pile -> pile.resource() == Resource.WOOD).mapToInt(pile -> pile.units()).sum();
            food = snapshot.piles().values().stream()
                    .filter(pile -> pile.resource() == Resource.FOOD).mapToInt(pile -> pile.units()).sum();
            stone = snapshot.piles().values().stream()
                    .filter(pile -> pile.resource() == Resource.STONE).mapToInt(pile -> pile.units()).sum();
            Map<Long, Cargo> cargoByPerson = new HashMap<>();
            int totalCarried = 0;
            for (var person : snapshot.colonists()) {
                cargoByPerson.put(person.id(), new Cargo(goods(person.cargoType()), person.cargo()));
                totalCarried += person.cargo();
            }
            cargo = Map.copyOf(cargoByPerson);
            carried = totalCarried;
        }

        public Tree treeAt(Cell cell) {
            var tree = snapshot.trees().get(cell);
            return tree == null ? null : new Tree(tree.marked(), tree.progress());
        }

        public Bush bushAt(Cell cell) {
            var bush = snapshot.bushes().get(cell);
            return bush == null ? null : new Bush(bush.marked(), bush.units());
        }

        public Rock rockAt(Cell cell) {
            var rock = snapshot.rocks().get(cell);
            return rock == null ? null : new Rock(rock.marked(), rock.progress());
        }

        public Plot plotAt(Cell cell) {
            var plot = snapshot.foodPlots().get(cell);
            return plot == null ? null : new Plot(switch (plot.kind()) {
                case VEGETABLE -> PlotKind.VEGETABLE;
                case ORCHARD -> PlotKind.ORCHARD;
                case COOP -> PlotKind.COOP;
            }, plot.units(),
                    plot.moisturePercent(), plot.status(season));
        }

        public Pile pileAt(Cell cell) {
            var pile = snapshot.piles().get(cell);
            return pile == null ? null : new Pile(goods(pile.resource()), pile.units());
        }

        public Designations.StockFilter stockpileAt(Cell cell) {
            var filter = snapshot.stockpiles().get(cell);
            return filter == null ? null : switch (filter) {
                case ANY -> Designations.StockFilter.ANY;
                case WOOD -> Designations.StockFilter.WOOD;
                case FOOD -> Designations.StockFilter.FOOD;
                case STONE -> Designations.StockFilter.STONE;
            };
        }

        public Cargo cargo(long personId) {
            return Objects.requireNonNull(cargo.get(personId), "Unknown colonist: " + personId);
        }

        public int unitsAt(Cell cell, Goods goods) {
            return snapshot.unitsAt(cell, switch (goods) {
                case WOOD -> Resource.WOOD;
                case FOOD -> Resource.FOOD;
                case STONE -> Resource.STONE;
            });
        }

        public int wood() { return wood; }
        public int food() { return food; }
        public int stone() { return stone; }
        public int carried() { return carried; }
        public int stackLimit() { return Economy.STACK_LIMIT; }
        public int carryLimit() { return Economy.CARRY_LIMIT; }
        public int chopTicks() { return Economy.CHOP_TICKS; }
        public int treeWood() { return Economy.TREE_WOOD; }
        public int quarryWork() { return com.colonystories.economy.internal.Rock.WORK; }
        public int rockStone() { return com.colonystories.economy.internal.Rock.YIELD; }
        public int hensPerCoop() { return FoodPlot.HENS_PER_COOP; }
    }
}
