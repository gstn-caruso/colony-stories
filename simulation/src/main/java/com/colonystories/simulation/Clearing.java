package com.colonystories.simulation;

import com.colonystories.economy.internal.Bush;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Tree;

import com.colonystories.simulation.ColonySnapshot.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

final class Clearing {
    private static final int BUSH_RATIONS = 4;
    private static final List<Cell> STARTING_BUSHES = List.of(new Cell(29, 27), new Cell(31, 27),
            new Cell(31, 26), new Cell(32, 28), new Cell(34, 28), new Cell(34, 26));

    private Clearing() {}

    static WorldSnapshot generate(String name, long seed) {
        int size = 64;
        WorldMap map = new WorldMap(size, size, Terrain.GRASS);
        Map<Cell, Tree> trees = new TreeMap<>();
        StatefulRandom random = new StatefulRandom(seed);
        double phase = random.nextInt(628) / 100.0;
        for (int y = 0; y < size; y++) {
            double river = 48 + 3 * Math.sin(y * 0.16 + phase) + 2 * Math.sin(y * 0.31);
            for (int x = 0; x < size; x++) {
                double bank = Math.abs(x - river);
                double clearing = Math.pow((x - 32) / 8.0, 2) + Math.pow((y - 32) / 6.0, 2);
                boolean meadow = clearing < 1.35;
                Terrain terrain = Terrain.GRASS;
                if (bank < 2.0) terrain = Terrain.WATER;
                else if (bank < 3.0) terrain = Terrain.SAND;
                else if (meadow && Math.sin(x * 0.41 + phase) + Math.cos(y * 0.65) > 1.2)
                    terrain = Terrain.SOIL;
                map.setTerrain(x, y, terrain);
                double density = 25 + 15 * Math.sin(x * 0.45 + phase) * Math.cos(y * 0.4);
                if (!meadow && bank > 3 && random.nextInt(100) < density) {
                    trees.put(new Cell(x, y), new Tree(false, 0));
                }
            }
        }
        for (Cell tree :
                List.of(
                        new Cell(26, 32),
                        new Cell(26, 34),
                        new Cell(37, 36),
                        new Cell(39, 31),
                        new Cell(28, 28),
                        new Cell(33, 37))) {
            trees.put(tree, new Tree(false, 0));
        }
        var people =
                List.of(
                        new Colonist(1, "Alba", new Cell(31, 32), Role.FREE, 0, Job.IDLE),
                        new Colonist(2, "Bruno", new Cell(33, 32), Role.FREE, 0, Job.IDLE));
        Map<Cell, Bush> bushes = new TreeMap<>();
        for (Cell cell : STARTING_BUSHES) bushes.put(cell, new Bush(false, BUSH_RATIONS));
        var supplies = Map.of(new Cell(32, 32), new ItemStack(Resource.FOOD, people.size()));
        return new WorldSnapshot(
                name,
                0,
                3,
                seed,
                random.state(),
                1,
                map.snapshot(),
                List.of(),
                new ColonySnapshot(trees, bushes, supplies, Map.of(), List.of(), people));
    }

    static ColonySnapshot supplyLegacyColony(MapSnapshot map, ColonySnapshot colony) {
        Set<Cell> walls = new HashSet<>();
        Set<Cell> occupied = new HashSet<>(colony.piles().keySet());
        occupied.addAll(colony.stockpiles().keySet());
        for (Building building : colony.buildings()) {
            var layout = building.layout();
            if (building.complete()) walls.addAll(layout.walls());
            occupied.addAll(layout.footprint());
            occupied.add(layout.approach());
        }
        for (Colonist person : colony.colonists()) {
            if (person.job().destination() != null) occupied.add(person.job().destination());
        }
        Cell camp = colony.colonists().getFirst().position();
        Routes access = new Routes(map.width(), map.height(), camp, cell ->
                map.contains(cell.x(), cell.y()) && map.terrainAt(cell.x(), cell.y()).walkable()
                        && !walls.contains(cell) && !colony.trees().containsKey(cell));
        List<Cell> clear = new ArrayList<>();
        for (int y = 0; y < map.height(); y++) {
            for (int x = 0; x < map.width(); x++) {
                Cell cell = new Cell(x, y);
                if (!occupied.contains(cell) && access.distance(cell) >= 0) clear.add(cell);
            }
        }
        if (clear.isEmpty()) return colony;
        clear.sort(Comparator.comparingInt(access::distance).thenComparing(Comparator.naturalOrder()));
        Cell supplies = clear.removeFirst();
        Map<Cell, ItemStack> piles = new TreeMap<>(colony.piles());
        piles.put(supplies, new ItemStack(Resource.FOOD, colony.colonists().size()));
        Map<Cell, Bush> bushes = new TreeMap<>();
        clear.sort(Comparator.comparingInt(cell -> Math.abs(access.distance(cell) - 5)));
        clear.stream().limit(STARTING_BUSHES.size())
                .forEach(cell -> bushes.put(cell, new Bush(false, BUSH_RATIONS)));
        return new ColonySnapshot(colony.trees(), bushes, piles, colony.stockpiles(),
                colony.buildings(), colony.colonists(), colony.foodPlots(), colony.professionSlots());
    }
}
