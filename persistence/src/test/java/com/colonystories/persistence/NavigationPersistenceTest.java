package com.colonystories.persistence;

import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.*;
import com.colonystories.simulation.NavigationSnapshot;
import com.colonystories.simulation.Terrain;
import com.colonystories.simulation.WorldMap;
import com.colonystories.simulation.WorldSnapshot;
import com.colonystories.simulation.WorldState;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class NavigationPersistenceTest {
    private static final Cell START = new Cell(1, 1);
    private static final Cell DISTANT_PILE = new Cell(310, 1);
    private static final Cell DISTANT_STORAGE = new Cell(314, 1);

    @TempDir
    Path directory;

    private final SaveRepository repository = new H2SaveRepository();

    @Test
    void resumesAnUnfinishedSearchWithTheSameBudgetAndReservations() {
        Path file = directory.resolve("busqueda.mv.db");
        WorldState world = distantPickup();
        world.advanceTicks(1);
        assertEquals(256, navigation(world).search().stream().filter(NavigationSnapshot.Visit::explored).count());
        assertTrue(navigation(world).search().stream().filter(visit -> !visit.explored()).count() > 1);
        assertEquals(Action.PICK_UP, courier(world).job().action());
        assertEquals(0, courier(world).cargo());
        assertEquals(4, world.colony().snapshot().unitsAt(DISTANT_PILE, Resource.WOOD));

        WorldState resumed = roundTrip(file, world);
        verifyContinuation(world, resumed, 317);
        assertEquals(4, resumed.colony().snapshot().unitsAt(DISTANT_STORAGE, Resource.WOOD));
    }

    @Test
    void resumesTheSecondTickOfASlowStepAndThenTheRestOfTheDelivery() {
        Path file = directory.resolve("entrega.mv.db");
        Cell sand = new Cell(2, 1);
        Cell storage = new Cell(6, 1);
        WorldMap map = corridor(8);
        map.setTerrain(sand.x(), sand.y(), Terrain.SAND);
        var person = new Colonist(1, "Alba", START, Role.HAUL, 4, new Job(Action.DELIVER, 0, null, storage, 4));
        WorldState world = fixture(map, person, Map.of(), storage);

        world.advanceTicks(1);
        assertEquals(START, courier(world).position());
        assertEquals(1, navigation(world).stepTicks());
        WorldState resumed = roundTrip(file, world);
        verifyContinuation(world, resumed, 1);
        assertEquals(sand, courier(resumed).position());
        assertEquals(0, navigation(resumed).stepTicks());
        assertEquals(4, courier(resumed).cargo());

        resumed = roundTrip(file, world);
        verifyContinuation(world, resumed, 5);
        assertEquals(4, resumed.colony().snapshot().unitsAt(storage, Resource.WOOD));
        assertTrue(resumed.colony().snapshot().navigation().isEmpty());
        assertEquals(0, courier(resumed).cargo());
    }

    @Test
    void schemaElevenLoadsWithItsPickupReservationAndCalculatesTheRouteWhenResumed() throws Exception {
        Path file = directory.resolve("esquema-11.mv.db");
        WorldState world = distantPickup();
        world.advanceTicks(1);
        repository.save(file, world.snapshot());
        try (var db = rawConnection(file); var sql = db.createStatement()) {
            sql.execute("DROP TABLE navigation_cells, colonist_navigation");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 11");
        }

        WorldSnapshot legacy = repository.load(file);
        assertEquals(world.colony().snapshot().colonists(), legacy.colony().colonists());
        assertEquals(world.colony().snapshot().piles(), legacy.colony().piles());
        assertEquals(world.colony().snapshot().stockpiles(), legacy.colony().stockpiles());
        assertTrue(legacy.colony().navigation().isEmpty());
        WorldState resumed = WorldState.restore(legacy);
        resumed.advanceTicks(1);
        assertEquals(START, courier(resumed).position());
        assertEquals(Action.PICK_UP, courier(resumed).job().action());
        assertFalse(navigation(resumed).search().isEmpty());
        roundTrip(file, resumed);
        resumed.advanceTicks(317);
        assertEquals(4, resumed.colony().snapshot().unitsAt(DISTANT_STORAGE, Resource.WOOD));
    }

    @Test
    void failureWritingARouteRollsBackThePreviousSearchAndWorldTogether() throws Exception {
        Path file = directory.resolve("navegacion-atomica.mv.db");
        WorldState world = distantPickup();
        world.advanceTicks(1);
        WorldSnapshot pending = world.snapshot();
        repository.save(file, pending);
        try (var db = rawConnection(file); var sql = db.createStatement()) {
            sql.execute("ALTER TABLE navigation_cells ADD CONSTRAINT only_search CHECK (travel_ticks IS NOT NULL)");
        }
        world.advanceTicks(1);
        assertFalse(navigation(world).route().isEmpty());
        assertThrows(SaveException.class, () -> repository.save(file, world.snapshot()));
        assertEquals(pending, repository.load(file));
    }

    private WorldState roundTrip(Path file, WorldState world) {
        WorldSnapshot snapshot = world.snapshot();
        repository.save(file, snapshot);
        WorldSnapshot loaded = repository.load(file);
        assertEquals(snapshot, loaded);
        return WorldState.restore(loaded);
    }

    private static void verifyContinuation(WorldState uninterrupted, WorldState resumed, int ticks) {
        for (int elapsed = 1; elapsed <= ticks; elapsed++) {
            uninterrupted.advanceTicks(1);
            resumed.advanceTicks(1);
            assertEquals(uninterrupted.snapshot(), resumed.snapshot(), "Diferencia después de " + elapsed + " ticks");
        }
    }

    private static WorldState distantPickup() {
        Job pickup = new Job(Action.PICK_UP, 0, DISTANT_PILE, DISTANT_STORAGE, 4);
        var colonist = new Colonist(1, "Alba", START, Role.HAUL, 0, pickup);
        WorldMap map = corridor(320);
        for (int x = 0; x < 320; x++) map.setTerrain(x, 0, Terrain.GRASS);
        return fixture(map, colonist, Map.of(DISTANT_PILE, new ItemStack(Resource.WOOD, 4)), DISTANT_STORAGE);
    }

    private static WorldMap corridor(int width) {
        WorldMap map = new WorldMap(width, 4, Terrain.WATER);
        for (int x = 0; x < width; x++) map.setTerrain(x, 1, Terrain.GRASS);
        return map;
    }

    private static WorldState fixture(WorldMap map, Colonist colonist, Map<Cell, ItemStack> piles, Cell storage) {
        var other = new Colonist(2, "Bruno", new Cell(1, 3), Role.FREE, 0, Job.IDLE);
        var colony = new ColonySnapshot(Map.of(), Map.of(), piles, Map.of(storage, Stockpile.WOOD),
                List.of(), List.of(colonist, other));
        return WorldState.restore(new WorldSnapshot("Navegación", 0, 3, 42, 42, 1, map.snapshot(), List.of(), colony));
    }

    private static Colonist courier(WorldState world) {
        return world.colony().snapshot().colonists().getFirst();
    }

    private static NavigationSnapshot navigation(WorldState world) {
        return world.colony().snapshot().navigation().get(1L);
    }

    private static Connection rawConnection(Path file) throws Exception {
        String path = file.toAbsolutePath().toString();
        return DriverManager.getConnection("jdbc:h2:file:" + path.substring(0, path.length() - ".mv.db".length()), "sa", "");
    }
}
