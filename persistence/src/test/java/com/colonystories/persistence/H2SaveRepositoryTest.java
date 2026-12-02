package com.colonystories.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.colonystories.simulation.MapSnapshot;
import com.colonystories.simulation.ScheduledCommand;
import com.colonystories.simulation.Terrain;
import com.colonystories.simulation.WorldCommand;
import com.colonystories.simulation.WorldSnapshot;
import com.colonystories.simulation.WorldState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class H2SaveRepositoryTest {
    @TempDir
    Path directory;

    private final SaveRepository repository = new H2SaveRepository();

    @Test
    void roundTripPersistsTheCompleteInitialStateToDisk() throws Exception {
        Path file = directory.resolve("una colonia/partida.mv.db");
        WorldState world = WorldState.create("Colonia con ñ", 16, 16, Long.MIN_VALUE);
        world.allocateEntityId();
        world.nextRandomInt(100);
        world.schedule(20, new WorldCommand.SetTerrain(2, 3, Terrain.STONE));
        world.advanceTicks(10);
        WorldSnapshot expected = world.snapshot();

        repository.save(file, expected);

        assertTrue(Files.size(file) > 0);
        assertEquals(expected, repository.load(file));
    }

    @Test
    void loadingMidScenarioPreservesTheContinuation() {
        Path file = directory.resolve("continuacion.mv.db");
        WorldState uninterrupted = WorldState.create("Colonia", 8, 8, 42);
        uninterrupted.schedule(25, new WorldCommand.SetTerrain(1, 1, Terrain.WATER));
        uninterrupted.schedule(25, new WorldCommand.SetTerrain(1, 1, Terrain.STONE));
        uninterrupted.schedule(40, new WorldCommand.SetTerrain(0, 0, Terrain.GRASS));
        uninterrupted.advanceTicks(12);
        repository.save(file, uninterrupted.snapshot());
        WorldState resumed = WorldState.restore(repository.load(file));

        for (int i = 0; i < 50; i++) {
            assertEquals(uninterrupted.nextRandomInt(100), resumed.nextRandomInt(100));
        }
        assertEquals(uninterrupted.allocateEntityId(), resumed.allocateEntityId());
        uninterrupted.advanceTicks(50);
        resumed.advanceTicks(50);
        assertEquals(uninterrupted.snapshot(), resumed.snapshot());
    }

    @Test
    void replacingASnapshotDoesNotRetainOldCellsOrCommands() {
        Path file = directory.resolve("reemplazo.mv.db");
        WorldState larger = WorldState.create("Anterior", 12, 12, 1);
        larger.schedule(100, new WorldCommand.SetTerrain(1, 1, Terrain.WATER));
        repository.save(file, larger.snapshot());
        WorldState smaller = WorldState.create("Nueva", 2, 3, 2);
        smaller.advanceTicks(3);

        repository.save(file, smaller.snapshot());

        assertEquals(smaller.snapshot(), repository.load(file));
    }

    @Test
    void aFailureAfterDeletingTheOldRowsRollsBackTheWholeSave() throws Exception {
        Path file = directory.resolve("atomica.mv.db");
        WorldSnapshot original = soilFixture();
        repository.save(file, original);
        try (Connection connection = rawConnection(file); Statement statement = connection.createStatement()) {
            // Fuerza un fallo real de inserción después del borrado y de escribir los metadatos nuevos.
            statement.execute("ALTER TABLE map_cells ADD CONSTRAINT no_water CHECK (terrain_type <> 'WATER')");
        }
        WorldState changed = WorldState.restore(original);
        changed.schedule(8, new WorldCommand.SetTerrain(0, 0, Terrain.WATER));
        changed.advanceTicks(1);

        assertThrows(SaveException.class, () -> repository.save(file, changed.snapshot()));

        assertEquals(original, repository.load(file));
    }

    @Test
    void incompatibleSchemasAreRejectedBeforeOverwritingTheSave() throws Exception {
        Path file = directory.resolve("version.mv.db");
        repository.save(file, soilFixture());
        try (Connection connection = rawConnection(file); Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE world_metadata SET schema_version = 999");
        }

        assertThrows(SaveException.class, () -> repository.load(file));
        assertThrows(SaveException.class, () -> repository.save(file,
                WorldState.create("No debe reemplazar", 3, 3, 99).snapshot()));

        try (Connection connection = rawConnection(file); Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery(
                        "SELECT schema_version, world_name, (SELECT COUNT(*) FROM map_cells) AS cells FROM world_metadata")) {
            assertTrue(row.next());
            assertEquals(999, row.getInt("schema_version"));
            assertEquals("Anterior", row.getString("world_name"));
            assertEquals(4, row.getInt("cells"));
        }
    }

    @Test
    void loadingAMissingSaveDoesNotCreateAnEmptyDatabase() {
        Path file = directory.resolve("no-existe.mv.db");
        assertThrows(SaveException.class, () -> repository.load(file));
        assertFalse(Files.exists(file));
    }

    @Test
    void incompleteMapsAreRejectedOnLoad() throws Exception {
        Path file = directory.resolve("incompleta.mv.db");
        repository.save(file, soilFixture());
        try (Connection connection = rawConnection(file); Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM map_cells WHERE cell_index = 1");
        }
        assertThrows(SaveException.class, () -> repository.load(file));
    }

    @Test
    void readsTheOriginalSchemaAndUpgradesItOnTheNextSave() throws Exception {
        Path file = directory.resolve("antigua.mv.db");
        WorldSnapshot old = soilFixture();
        repository.save(file, old);
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("DROP TABLE colony_tiles, colonists, buildings");
            sql.execute("DROP TABLE colony");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 1");
        }
        assertEquals(old, repository.load(file));
        WorldState resumed = WorldState.restore(repository.load(file));
        resumed.advanceTicks(20);
        repository.save(file, resumed.snapshot());
        assertEquals(resumed.snapshot(), repository.load(file));
    }

    @Test
    void listingColoniesUsesSaveTimeAndPreservesSeparateFilesForEqualNames() {
        Path first = directory.resolve("primera.mv.db");
        Path second = directory.resolve("segunda.mv.db");
        var repository = new H2SaveRepository();
        WorldSnapshot initial = WorldState.newColony("Bosque", 19).snapshot();
        repository.save(first, initial);
        repository.save(second, initial);
        var entries = repository.colonies(directory);
        assertEquals(List.of(second, first), entries.stream().map(H2SaveRepository.SavedColony::file).toList());
        repository.load(first);
        assertEquals(entries, repository.colonies(directory));
        repository.save(first, initial);
        assertEquals(first, repository.colonies(directory).getFirst().file());
    }

    private static WorldSnapshot soilFixture() {
        return new WorldSnapshot("Anterior", 7, 3, 1, -54321, 2,
                new MapSnapshot(2, 2, List.of(Terrain.SOIL, Terrain.SOIL, Terrain.SOIL, Terrain.SOIL)),
                List.of(new ScheduledCommand(20, 1, new WorldCommand.SetTerrain(1, 1, Terrain.GRASS))));
    }

    private static Connection rawConnection(Path file) throws Exception {
        String path = file.toAbsolutePath().toString();
        return DriverManager.getConnection("jdbc:h2:file:" + path.substring(0, path.length() - ".mv.db".length()), "sa", "");
    }
}
