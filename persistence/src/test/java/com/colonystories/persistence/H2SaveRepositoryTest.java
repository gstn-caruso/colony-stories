package com.colonystories.persistence;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.Action;
import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.ColonySnapshot.Job;
import com.colonystories.simulation.ColonySnapshot.JobReason;
import com.colonystories.simulation.ColonySnapshot.Role;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.economy.internal.FoodPlot;
import com.colonystories.simulation.MapSnapshot;
import com.colonystories.simulation.MindState;
import com.colonystories.simulation.RationDecision;
import com.colonystories.simulation.ScarcityMemory;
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
import java.util.Map;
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
    void givenCabinWithoutDeliveredWood_whenLoadingWithWorkProgress_thenRejectsSave() throws Exception {
        Path file = directory.resolve("cabana-corrupta.mv.db");
        WorldState world = WorldState.newColony("Colonia", 42);
        world.colony().place(BuildingType.CABIN, new Cell(28, 33), 0);
        repository.save(file, world.snapshot());
        try (Connection connection = rawConnection(file); Statement statement = connection.createStatement()) {
            assertEquals(1, statement.executeUpdate("UPDATE buildings SET progress = 1 WHERE delivered = 0"));
        }

        assertThrows(SaveException.class, () -> repository.load(file));
    }

    @Test
    void readsTheOriginalSchemaAndUpgradesItOnTheNextSave() throws Exception {
        Path file = directory.resolve("antigua.mv.db");
        WorldSnapshot old = soilFixture();
        repository.save(file, old);
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("DROP TABLE navigation_cells, colonist_navigation");
            sql.execute("DROP TABLE hunger_memories, ration_shares_received, ration_decisions");
            sql.execute("DROP TABLE food_memories, mind_decisions, colonist_minds");
            sql.execute("DROP TABLE profession_experience, profession_slots");
            sql.execute("DROP TABLE paused_jobs, food_plots, colony_tiles, colonists, buildings");
            sql.execute("DROP TABLE colony_rocks, pending_returns");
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
    void listsAndUpgradesAColonyFromBeforeHungerWithoutReplacingItsWood() throws Exception {
        Path file = directory.resolve("colonia-v2.mv.db");
        var saves = new H2SaveRepository();
        WorldSnapshot before = WorldState.newColony("Bosque antiguo", 42).snapshot();
        saves.save(file, before);
        Cell stockpile = new Cell(32, 32);
        int stockpileIndex = stockpile.y() * before.map().width() + stockpile.x();
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("DROP TABLE paused_jobs, food_plots");
            sql.execute("ALTER TABLE colony_tiles DROP COLUMN bush_marked, bush_units, stack_kind, stack_units, stock_filter");
            sql.execute("ALTER TABLE colonists DROP COLUMN cargo_kind, job_kind, hunger, health");
            sql.execute("ALTER TABLE buildings DROP COLUMN owner_id");
            sql.executeUpdate("UPDATE colony_tiles SET wood = 7, stockpile = TRUE WHERE cell = " + stockpileIndex);
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 2");
        }

        assertEquals(file, saves.colonies(directory).getFirst().file());
        WorldSnapshot migrated = saves.load(file);
        assertEquals(7, migrated.colony().unitsAt(stockpile, Resource.WOOD));
        assertEquals(Stockpile.WOOD, migrated.colony().stockpiles().get(stockpile));
        assertEquals(2, migrated.colony().piles().values().stream()
                .filter(pile -> pile.resource() == Resource.FOOD).mapToInt(pile -> pile.units()).sum());
        assertFalse(migrated.colony().bushes().isEmpty());
        assertEquals(before.colony().colonists(), migrated.colony().colonists());

        saves.save(file, migrated);

        assertEquals(migrated, saves.load(file));
        try (Connection db = rawConnection(file); Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT schema_version FROM world_metadata")) {
            assertTrue(rows.next());
            assertEquals(14, rows.getInt(1));
        }
    }

    @Test
    void upgradesOldAssignmentsAndKeepsProfessionSlotsAndExperienceAcrossReloads() throws Exception {
        Path file = directory.resolve("oficios.mv.db");
        WorldState old = WorldState.newColony("Oficios", 42);
        old.colony().assign(1, Role.GATHER);
        repository.save(file, old.snapshot());
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("DROP TABLE profession_experience, profession_slots");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 4");
        }
        WorldState world = WorldState.restore(repository.load(file));
        assertEquals(old.snapshot(), world.snapshot());
        assertTrue(world.colony().setProfessionSlots(Role.LUMBER, 2));
        assertTrue(world.colony().markTree(new Cell(26, 32), true));
        assertTrue(world.colony().markTree(new Cell(26, 34), true));
        world.advanceTicks(60);
        WorldSnapshot trained = world.snapshot();
        assertEquals(Role.GATHER, trained.colony().colonists().getFirst().role());
        assertEquals(2, trained.colony().slots(Role.LUMBER));
        assertEquals(1, trained.colony().occupiedSlots(Role.LUMBER));
        assertTrue(trained.colony().colonists().getLast().experienceIn(Role.LUMBER) > 0);

        repository.save(file, trained);
        WorldState reloaded = WorldState.restore(repository.load(file));
        assertEquals(trained, reloaded.snapshot());
        reloaded.advanceTicks(120);
        world.advanceTicks(120);
        assertEquals(world.snapshot(), reloaded.snapshot());
    }

    @Test
    void versionFiveKeepsInProgressWorkAndStartsWithSeededBoldness() throws Exception {
        Path file = directory.resolve("intenciones-anteriores.mv.db");
        WorldState original = WorldState.newColony("Tala pendiente", 42);
        var initial = original.snapshot().colony().colonists().getFirst();
        Cell tree = new Cell(26, 32);
        assertTrue(original.colony().markTree(tree, true));
        original.advanceTicks(1);
        var working = original.snapshot().colony().colonists().getFirst();
        assertEquals(Action.CHOP, working.job().action());

        repository.save(file, original.snapshot());
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("ALTER TABLE colonists DROP COLUMN boldness_adjustment, choice_reason");
            sql.execute("ALTER TABLE paused_jobs DROP COLUMN choice_reason");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 5");
        }

        WorldState loaded = WorldState.restore(repository.load(file));
        var recovered = loaded.snapshot().colony().colonists().getFirst();
        assertEquals(initial.boldness(42), recovered.boldness(42));
        assertEquals(0, recovered.boldnessAdjustment());
        assertEquals(working.position(), recovered.position());
        assertEquals(working.job().action(), recovered.job().action());
        assertEquals(working.job().source(), recovered.job().source());
        assertEquals(working.job().destination(), recovered.job().destination());
        assertEquals(JobReason.ONGOING_WORK, recovered.job().reason());

        loaded.advanceTicks(60);
        assertFalse(loaded.snapshot().colony().trees().containsKey(tree));
        repository.save(file, loaded.snapshot());
        assertEquals(loaded.snapshot(), repository.load(file));
    }

    @Test
    void versionSixStartsWithZeroFatigueAndKeepsWorkInProgress() throws Exception {
        Path file = directory.resolve("antes-del-descanso.mv.db");
        WorldState original = WorldState.newColony("Tala pendiente", 42);
        Cell tree = new Cell(26, 32);
        assertTrue(original.colony().markTree(tree, true));
        original.advanceTicks(1);
        var working = original.snapshot().colony().colonists().getFirst();
        assertEquals(Action.CHOP, working.job().action());
        assertEquals(1, working.fatigue());
        repository.save(file, original.snapshot());
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("ALTER TABLE colonists DROP COLUMN fatigue");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 6");
        }

        WorldState loaded = WorldState.restore(repository.load(file));

        assertTrue(loaded.snapshot().colony().colonists().stream().allMatch(person -> person.fatigue() == 0));
        assertEquals(working.job(), loaded.snapshot().colony().colonists().getFirst().job());
        loaded.advanceTicks(60);
        assertFalse(loaded.snapshot().colony().trees().containsKey(tree));
        repository.save(file, loaded.snapshot());
        assertEquals(loaded.snapshot(), repository.load(file));
    }

    @Test
    void versionSevenLoadsWithoutScarcityTablesAndUsesSeededPredisposition() throws Exception {
        Path file = directory.resolve("antes-de-la-escasez.mv.db");
        WorldState original = WorldState.newColony("Claro", 5);
        original.advanceTicks(24);
        repository.save(file, original.snapshot());
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("DROP TABLE hunger_memories, ration_shares_received, ration_decisions");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 7");
        }

        WorldSnapshot loaded = repository.load(file);

        var people = loaded.colony().colonists();
        assertTrue(people.stream().allMatch(person -> person.scarcity().equals(ScarcityMemory.EMPTY)));
        assertTrue(people.stream().allMatch(person -> person.mind().equals(MindState.EMPTY)));
        assertEquals(original.snapshot().colony().piles(), loaded.colony().piles());
        assertEquals(original.snapshot().tick(), loaded.tick());
        assertEquals(2, people.getFirst().sharingPredisposition(loaded.generationSeed()));
        assertEquals(1, people.getLast().sharingPredisposition(loaded.generationSeed()));
        repository.save(file, loaded);
        assertEquals(loaded, repository.load(file));
    }

    @Test
    void versionEightKeepsScarcityHistoryAndStartsGenerosityFromTheSeed() throws Exception {
        Path file = directory.resolve("antes-de-la-entrega.mv.db");
        var initial = WorldState.newColony("Claro con recuerdos", 5).snapshot();
        var decision = new RationDecision(6, 2, new Cell(32, 32), RationDecision.Status.SHARED,
                2, 3, 0, 0, true, 1, false);
        var giverMemory = new ScarcityMemory(List.of(3L), Map.of(), decision, 1);
        var receiverMemory = new ScarcityMemory(List.of(), Map.of(1L, 1), null, -1);
        var alba = new Colonist(1, "Alba", new Cell(31, 32), Role.FREE, null, 0, Job.IDLE,
                67, 100, Job.IDLE, Map.of(), 0, 0, giverMemory);
        var bruno = new Colonist(2, "Bruno", new Cell(33, 32), Role.FREE, null, 0, Job.IDLE,
                31, 100, Job.IDLE, Map.of(), 0, 0, receiverMemory);
        var original = initial.colony();
        var colony = new ColonySnapshot(original.trees(), original.bushes(), original.piles(), original.stockpiles(),
                original.buildings(), List.of(alba, bruno), original.foodPlots(), original.professionSlots());
        var snapshot = new WorldSnapshot(initial.name(), 24, initial.nextEntityId(), initial.generationSeed(),
                initial.randomState(), initial.nextCommandSequence(), initial.map(), initial.pendingCommands(), colony);
        repository.save(file, snapshot);
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("ALTER TABLE colonists DROP COLUMN generosity_adjustment");
            sql.execute("ALTER TABLE ration_decisions DROP COLUMN generosity");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 8");
        }

        var loaded = repository.load(file);
        var people = loaded.colony().colonists();
        assertEquals(2, people.getFirst().generosity(loaded.generationSeed()));
        assertEquals(1, people.getLast().generosity(loaded.generationSeed()));
        var loadedGiver = people.getFirst().scarcity();
        assertEquals(List.of(3L), loadedGiver.maximumHungerTicks());
        assertEquals(RationDecision.Status.SHARED, loadedGiver.lastDecision().status());
        assertEquals(2, loadedGiver.lastDecision().generosity());
        assertEquals(Map.of(1L, 1), people.getLast().scarcity().sharesReceived());

        repository.save(file, loaded);
        assertEquals(loaded, repository.load(file));
    }

    @Test
    void readsVersionThreeWithoutFarmTablesAndContinuesAFarmAfterSaving() throws Exception {
        Path file = directory.resolve("quinta.mv.db");
        WorldSnapshot old = WorldState.newColony("Quinta", 42).snapshot();
        repository.save(file, old);
        try (Connection db = rawConnection(file); Statement sql = db.createStatement()) {
            sql.execute("DROP TABLE food_plots");
            sql.executeUpdate("UPDATE world_metadata SET schema_version = 3");
        }
        assertEquals(file, new H2SaveRepository().colonies(directory).getFirst().file());
        assertEquals(old, repository.load(file));

        WorldState original = WorldState.restore(repository.load(file));
        Cell lettuce = new Cell(30, 30);
        Cell orchard = new Cell(30, 31);
        Cell stock = new Cell(34, 31);
        assertTrue(original.colony().plant(lettuce, FoodPlot.Kind.VEGETABLE));
        assertTrue(original.colony().plant(orchard, FoodPlot.Kind.ORCHARD));
        assertTrue(original.colony().addStockpile(stock, Stockpile.FOOD));
        WorldSnapshot harvesting = original.snapshot();
        for (int i = 0; i < 2500 && !harvesting.colony().colonists().stream()
                .anyMatch(person -> person.job().action() == Action.HARVEST); i++) {
            original.advanceTicks(1);
            harvesting = original.snapshot();
        }
        assertTrue(harvesting.colony().colonists().stream()
                .anyMatch(person -> person.job().action() == Action.HARVEST && lettuce.equals(person.job().destination())));
        assertTrue(harvesting.colony().foodPlots().get(lettuce).units() > 0);
        repository.save(file, harvesting);
        WorldSnapshot restored = repository.load(file);
        assertEquals(harvesting, restored);
        assertEquals(harvesting.calendar(), restored.calendar());

        WorldState resumed = WorldState.restore(restored);
        original.advanceTicks(450);
        resumed.advanceTicks(450);
        assertEquals(original.snapshot(), resumed.snapshot());
        assertTrue(resumed.snapshot().colony().unitsAt(stock, Resource.FOOD) > 0);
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
