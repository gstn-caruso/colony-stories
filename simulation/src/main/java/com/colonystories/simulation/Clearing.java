package com.colonystories.simulation;

import com.colonystories.simulation.ColonySnapshot.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

final class Clearing {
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
        return new WorldSnapshot(
                name,
                0,
                3,
                seed,
                random.state(),
                1,
                map.snapshot(),
                List.of(),
                new ColonySnapshot(trees, Map.of(), Set.of(), List.of(), people));
    }
}
