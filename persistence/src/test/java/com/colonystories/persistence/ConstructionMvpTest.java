package com.colonystories.persistence;

import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Rock;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.*;
import com.colonystories.simulation.RoomPlan;
import com.colonystories.simulation.Terrain;
import com.colonystories.simulation.WorldCommand;
import com.colonystories.simulation.WorldMap;
import com.colonystories.simulation.WorldSnapshot;
import com.colonystories.simulation.WorldState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

import static com.colonystories.economy.internal.Economy.STACK_LIMIT;
import static com.colonystories.simulation.ColonySnapshot.*;
import static org.junit.jupiter.api.Assertions.*;

class ConstructionMvpTest {
    @TempDir Path directory;
    private final H2SaveRepository saves = new H2SaveRepository();

    @Test
    void quarriesStocksAndBuildsAFloorWithDeterministicReloads() {
        WorldState world = WorldState.newColony("Piedra para el cuarto", 42);
        var colony = world.colony();
        assertEquals(2, colony.snapshot().rocks().size());
        Cell rock = colony.snapshot().rocks().keySet().iterator().next();
        assertFalse(colony.walkable(rock));
        assertTrue(colony.assign(1, Role.GATHER));
        assertTrue(colony.assign(2, Role.HAUL));
        Cell stock = new Cell(32, 30);
        assertTrue(colony.addStockpile(stock, Stockpile.STONE));
        assertTrue(colony.markRock(rock, true));
        until(world, () -> colony.snapshot().rocks().get(rock).progress() > 0);
        advanceWithReloadCheck(world, "extracción", Rock.WORK);
        until(world, () -> colony.snapshot().unitsAt(stock, Resource.STONE) == Rock.YIELD);
        assertTrue(colony.walkable(rock));

        Cell from = new Cell(28, 30);
        Cell to = new Cell(29, 30);
        var trace = colony.previewTrace(BuildingType.STONE_FLOOR, from, to);
        assertTrue(trace.placement().valid(), trace.placement().reason());
        assertEquals(2, trace.cost());
        colony.placeTrace(BuildingType.STONE_FLOOR, from, to);
        assertFalse(colony.preview(BuildingType.WALL, from, 0).valid());
        until(world, () -> colony.snapshot().colonists().stream().anyMatch(person ->
                person.job().action() == Action.DELIVER && person.cargoType() == Resource.STONE));
        advanceWithReloadCheck(world, "entrega", 10);
        until(world, () -> colony.floorAt(from).complete() && colony.floorAt(to).complete());
        assertEquals(4, colony.snapshot().unitsAt(stock, Resource.STONE));
        assertTrue(colony.walkable(from));
        assertTrue(colony.addStockpile(from, Stockpile.STONE));
        assertEquals(Stockpile.STONE, colony.snapshot().stockpiles().get(from));

        Cell end = new Cell(31, 30);
        assertEquals(4, colony.previewTrace(BuildingType.WALL, from, end).cost());
        colony.placeTrace(BuildingType.WALL, from, end);
        var blocked = colony.previewTrace(BuildingType.WALL, new Cell(32, 30), from);
        assertEquals(end, blocked.placement().problem());
        WorldSnapshot before = world.snapshot();
        assertThrows(IllegalArgumentException.class, () -> colony.placeTrace(BuildingType.WALL, new Cell(32, 30), from));
        assertEquals(before, world.snapshot());
        assertTrue(colony.floorAt(from).complete());
    }

    @Test
    void opensDoorForRestWaitsForOccupantAndKeepsTheRoomUntilAWallIsRemoved() {
        WorldMap map = new WorldMap(13, 12, Terrain.GRASS);
        RoomPlan room = new RoomPlan(new Cell(4, 4), new Cell(8, 7));
        Cell door = new Cell(6, 4);
        Cell foot = new Cell(5, 5);
        Cell side = new Cell(4, 5);
        Building floor = finished(20, BuildingType.WOOD_FLOOR, side);
        List<Building> buildings = new ArrayList<>();
        for (Cell wall : room.perimeter()) {
            if (!wall.equals(door)) buildings.add(finished(20 + buildings.size() + 1, BuildingType.WALL, wall));
        }
        buildings.addFirst(floor);
        buildings.add(finished(40, BuildingType.DOOR, door));
        buildings.add(new Building(41, BuildingType.BED, foot, 0, true, 0, 0, FULL_CONDITION, 1));
        Colonist sleeper = new Colonist(1, "Alba", door.plus(0, -1), Role.BUILD, null, 0,
                Job.IDLE, 0, MAX_HEALTH, Job.IDLE, Map.of(), 0, FATIGUE_REST_THRESHOLD);
        var colonySnapshot = new ColonySnapshot(Map.of(), Map.of(), Map.of(), Map.of(), buildings,
                List.of(sleeper, worker(2, new Cell(2, 2))), Map.of(), Map.of(), Map.of(),
                Map.of(40L, DoorState.CLOSED), Map.of(), List.of());
        WorldState world = fixture(map, colonySnapshot);
        var colony = world.colony();
        assertFalse(colony.walkable(door));
        assertEquals(6, colony.roomSize(foot));

        world.advanceTicks(1);
        assertEquals(sleeper.position(), colony.snapshot().colonists().getFirst().position());
        assertEquals(DoorState.AUTO_OPEN, colony.snapshot().doors().get(40L));
        advanceWithReloadCheck(world, "abriendo", 1);
        assertEquals(door, colony.snapshot().colonists().getFirst().position());
        assertTrue(colony.setDoorOpen(40, false));
        assertEquals(DoorState.CLOSING, colony.snapshot().doors().get(40L));
        assertTrue(colony.walkable(door));
        advanceWithReloadCheck(world, "cruce", 1);
        assertFalse(colony.walkable(door));
        assertEquals(6, colony.roomSize(foot));
        until(world, () -> colony.snapshot().colonists().getFirst().position().equals(foot));

        assertTrue(colony.setDoorOpen(40, true));
        world.advanceTicks(3);
        assertEquals(DoorState.HELD_OPEN, colony.snapshot().doors().get(40L));
        long wall = colony.buildingAt(side).id();
        assertTrue(colony.designateDismantling(wall));
        assertFalse(colony.designateDismantling(floor.id()));
        until(world, () -> colony.buildingAt(side) == null);
        assertEquals(0, colony.roomSize(foot));
        assertEquals(floor, colony.floorAt(side));
        assertTrue(colony.walkable(side));
        assertTrue(colony.designateDismantling(floor.id()));
        until(world, () -> colony.floorAt(side) == null);
        assertEquals(2, total(world, Resource.WOOD));
    }

    @Test
    void cancellationKeepsCargoAndQueuesDeliveredWoodUntilSpaceOpens() {
        WorldMap map = new WorldMap(12, 10, Terrain.GRASS);
        Cell release = new Cell(0, 5);
        map.setTerrain(release.x(), release.y(), Terrain.WATER);
        Building plan = new Building(3, BuildingType.CABIN, new Cell(2, 4), 0, false, 4, 4, FULL_CONDITION);
        Cell stand = plan.layout().workStands().getFirst();
        Colonist hauler = new Colonist(2, "Bruno", new Cell(2, 2), Role.HAUL, Resource.WOOD, 4,
                new Job(Action.DELIVER, plan.id(), null, stand, 4, Resource.WOOD),
                0, MAX_HEALTH, Job.IDLE);
        WorldState world = fixture(map, new ColonySnapshot(Map.of(), Map.of(), fullGround(map), Map.of(),
                List.of(plan), List.of(worker(1, new Cell(1, 1)), hauler)));
        var colony = world.colony();
        assertTrue(colony.cancel(plan.id()));
        assertTrue(colony.snapshot().buildings().isEmpty());
        assertEquals(4, colony.snapshot().pendingReturns().getFirst().units());
        assertEquals(4, colony.snapshot().colonists().getLast().cargo());
        assertEquals(Job.IDLE, colony.snapshot().colonists().getLast().job());
        assertEquals(8, total(world, Resource.WOOD));
        advanceWithReloadCheck(world, "devolución bloqueada", 3);
        assertEquals(4, colony.snapshot().pendingReturns().getFirst().units());

        openCell(world, release);
        until(world, () -> colony.snapshot().unitsAt(release, Resource.WOOD) == 8);
        assertTrue(colony.snapshot().pendingReturns().isEmpty());
        assertEquals(8, total(world, Resource.WOOD));
    }

    @Test
    void dismantlingWaitsForAllOutputsAndPreservesEggsRepairsAndDepotPiles() {
        WorldMap map = new WorldMap(16, 12, Terrain.GRASS);
        Cell first = new Cell(0, 5);
        Cell second = new Cell(0, 6);
        map.setTerrain(first.x(), first.y(), Terrain.WATER);
        map.setTerrain(second.x(), second.y(), Terrain.WATER);
        Building coop = new Building(3, BuildingType.COOP, new Cell(3, 4), 0, true, 1, 0, 7000);
        Building depot = finished(4, BuildingType.DEPOT, new Cell(9, 4));
        Cell nest = coop.layout().inside().getFirst();
        Cell stored = depot.layout().inside().getFirst();
        Map<Cell, ItemStack> piles = fullGround(map);
        coop.layout().footprint().forEach(piles::remove);
        depot.layout().footprint().forEach(piles::remove);
        piles.put(stored, new ItemStack(Resource.STONE, 6));
        var state = new ColonySnapshot(Map.of(), Map.of(), piles, Map.of(), List.of(coop, depot),
                List.of(worker(1, nest), worker(2, new Cell(3, 3))),
                Map.of(nest, new FoodPlot(FoodPlot.Kind.COOP, 0, 0, 4)));
        WorldState world = fixture(map, state);
        var colony = world.colony();

        assertTrue(colony.designateDismantling(coop.id()));
        until(world, () -> colony.snapshot().dismantling().get(coop.id()) > 0);
        assertTrue(colony.cancelDismantling(coop.id()));
        assertTrue(colony.designateDismantling(coop.id()));
        until(world, () -> colony.snapshot().dismantling().get(coop.id()) > 0);
        advanceWithReloadCheck(world, "desmontaje", coop.type().dismantleWork() + 5);
        assertEquals(coop.type().dismantleWork(), colony.snapshot().dismantling().get(coop.id()));
        assertTrue(colony.siteBlockage(coop.id()).contains("espacio"));
        assertTrue(colony.snapshot().colonists().stream().noneMatch(p -> coop.layout().footprint().contains(p.position())));
        assertEquals(4, colony.snapshot().foodPlots().get(nest).units());
        assertEquals(1, colony.buildingAt(nest).delivered());

        openCell(world, first);
        world.advanceTicks(5);
        assertNotNull(colony.buildingAt(nest));
        assertFalse(colony.snapshot().piles().containsKey(first));
        assertTrue(colony.siteBlockage(coop.id()).contains("espacio"));
        openCell(world, second);
        until(world, () -> colony.buildingAt(nest) == null);
        assertEquals(4, total(world, Resource.WOOD));
        assertEquals(4, total(world, Resource.FOOD));
        assertFalse(colony.snapshot().foodPlots().containsKey(nest));

        int stoneAtDesignation = colony.snapshot().unitsAt(stored, Resource.STONE);
        int stoneTotal = total(world, Resource.STONE);
        assertTrue(colony.designateDismantling(depot.id()));
        until(world, () -> colony.buildingAt(stored) == null);
        assertEquals(stoneAtDesignation, colony.snapshot().unitsAt(stored, Resource.STONE));
        assertEquals(stoneTotal, total(world, Resource.STONE));
        assertEquals(10, total(world, Resource.WOOD));
    }

    @Test
    void migratesSchemaTenWithOpenDoorsAndRocksOutsideTheOnlyPassage() throws Exception {
        WorldMap map = new WorldMap(11, 5, Terrain.WATER);
        for (int x = 0; x < 11; x++) map.setTerrain(x, 2, Terrain.GRASS);
        Cell left = new Cell(2, 1);
        Cell right = new Cell(8, 3);
        map.setTerrain(left.x(), left.y(), Terrain.GRASS);
        map.setTerrain(right.x(), right.y(), Terrain.GRASS);
        Building door = finished(3, BuildingType.DOOR, new Cell(5, 2));
        var state = new ColonySnapshot(Map.of(), Map.of(), Map.of(), Map.of(), List.of(door),
                List.of(worker(1, new Cell(0, 2)), worker(2, new Cell(10, 2))));
        Path file = directory.resolve("versión-10.mv.db");
        saves.save(file, fixture(map, state).snapshot());
        Path database = directory.resolve("versión-10");
        try (var connection = DriverManager.getConnection("jdbc:h2:file:" + database, "sa", "");
                var sql = connection.createStatement()) {
            sql.execute("DROP TABLE colony_rocks, pending_returns");
            sql.execute("ALTER TABLE buildings DROP COLUMN door_state, dismantle_progress");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 10");
        }
        WorldSnapshot migrated = saves.load(file);
        assertEquals(DoorState.HELD_OPEN, migrated.colony().doors().get(door.id()));
        assertTrue(WorldState.restore(migrated).colony().walkable(door.origin()));
        assertEquals(Map.of(left, new Rock(false, 0), right, new Rock(false, 0)), migrated.colony().rocks());
        saves.save(file, migrated);
        assertEquals(migrated, saves.load(file));
    }

    private static WorldState fixture(WorldMap map, ColonySnapshot colony) {
        return WorldState.restore(new WorldSnapshot("Prueba de construcción", 0, 100, 42, 7, 1,
                map.snapshot(), List.of(), colony));
    }

    private static Building finished(long id, BuildingType type, Cell origin) {
        return new Building(id, type, origin, 0, true, 0, 0, FULL_CONDITION);
    }

    private static Colonist worker(long id, Cell position) {
        return new Colonist(id, "Colono " + id, position, Role.BUILD, 0, Job.IDLE);
    }

    private static Map<Cell, ItemStack> fullGround(WorldMap map) {
        var terrain = map.snapshot();
        Map<Cell, ItemStack> piles = new TreeMap<>();
        for (int y = 0; y < terrain.height(); y++) {
            for (int x = 0; x < terrain.width(); x++) {
                if (terrain.terrainAt(x, y).walkable()) piles.put(new Cell(x, y), new ItemStack(Resource.STONE, STACK_LIMIT));
            }
        }
        return piles;
    }

    private static void openCell(WorldState world, Cell cell) {
        world.schedule(world.snapshot().tick() + 1, new WorldCommand.SetTerrain(cell.x(), cell.y(), Terrain.GRASS));
    }

    private static int total(WorldState world, Resource material) {
        var colony = world.snapshot().colony();
        int ground = colony.piles().values().stream().filter(pile -> pile.resource() == material)
                .mapToInt(ItemStack::units).sum();
        int carried = colony.colonists().stream().filter(person -> person.cargoType() == material)
                .mapToInt(Colonist::cargo).sum();
        int pending = colony.pendingReturns().stream().filter(result -> result.material() == material)
                .mapToInt(PendingReturn::units).sum();
        return ground + carried + pending;
    }

    private void advanceWithReloadCheck(WorldState world, String name, int ticks) {
        Path file = directory.resolve(name + ".mv.db");
        WorldSnapshot before = world.snapshot();
        saves.save(file, before);
        WorldState resumed = WorldState.restore(saves.load(file));
        assertEquals(before, resumed.snapshot());
        resumed.advanceTicks(ticks);
        world.advanceTicks(ticks);
        assertEquals(world.snapshot(), resumed.snapshot());
    }

    private static void until(WorldState world, BooleanSupplier done) {
        for (int tick = 0; tick < 600 && !done.getAsBoolean(); tick++) world.advanceTicks(1);
        assertTrue(done.getAsBoolean(), "La condición sigue pendiente al tick " + world.snapshot().tick());
    }
}
