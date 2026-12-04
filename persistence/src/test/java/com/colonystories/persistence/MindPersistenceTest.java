package com.colonystories.persistence;

import com.colonystories.economy.internal.Bush;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.*;
import com.colonystories.simulation.MapSnapshot;
import com.colonystories.simulation.MindState;
import com.colonystories.simulation.RationDecision;
import com.colonystories.simulation.ScarcityMemory;
import com.colonystories.simulation.Terrain;
import com.colonystories.simulation.WorldSnapshot;
import com.colonystories.simulation.WorldState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.colonystories.simulation.ColonySnapshot.*;
import static org.junit.jupiter.api.Assertions.*;

class MindPersistenceTest {
    @TempDir Path directory;
    private final SaveRepository repository = new H2SaveRepository();
    private static final long SEED = 5;

    @Test
    void resumeWhileTheRecipientAndTheEmergencyHarvesterAreBothTraveling() {
        WorldState world = rationWorld();
        world.advanceTicks(1);

        assertEquals(RationDecision.Status.PENDING, first(world).scarcity().lastDecision().status());
        assertEquals(JobReason.EMERGENCY_HARVEST, first(world).job().reason());
        assertFalse(first(world).mind().food().isEmpty());
        assertSameContinuation(world, "recoleccion", 15);
    }

    @Test
    void resumeWithPostponedWorkAndAgainWhileRestingWithGuilt() {
        Cell destination = new Cell(0, 2);
        var cabin = new Building(3, BuildingType.CABIN, new Cell(6, 4), 0, true, 0, 0, FULL_CONDITION);
        var job = new Job(Action.DELIVER, 0, null, destination, 2, Resource.WOOD, JobReason.OWN_PROFESSION);
        var first = new Colonist(1, "Alba", new Cell(14, 2), Role.HAUL, Resource.WOOD, 2, job, 0,
                MAX_HEALTH, Job.IDLE, Map.of(), 0, FATIGUE_REST_THRESHOLD - 1);
        var second = new Colonist(2, "Bruno", new Cell(14, 10), Role.FREE, 0, Job.IDLE);
        var colony = new ColonySnapshot(Map.of(), Map.of(), Map.of(), Map.of(destination, Stockpile.WOOD),
                List.of(cabin), List.of(first, second));
        WorldState world = restore(colony);
        world.advanceTicks(1);
        assertEquals(job, first(world).mind().duty().postponed());
        assertSameContinuation(WorldState.restore(world.snapshot()), "compromiso", 45);
        for (int tick = 0; tick < 25 && !first(world).mind().duty().resting(); tick++) {
            world.advanceTicks(1);
        }

        assertTrue(first(world).mind().duty().resting());
        assertTrue(first(world).mind().duty().guiltTick() > 0);
        assertSameContinuation(world, "descanso", 45);
    }

    @Test
    void schemaTwelveKeepsScarcityHistoryAndStartsWithAnEmptyMindRecord() throws Exception {
        WorldState world = rationWorld();
        world.advanceTicks(14);
        WorldSnapshot before = world.snapshot();
        assertEquals(RationDecision.Status.SHARED, first(world).scarcity().lastDecision().status());
        assertNotNull(first(world).mind().ration());
        Path base = directory.resolve("version-12");
        Path file = Path.of(base + ".mv.db");
        repository.save(file, before);
        try (var connection = DriverManager.getConnection("jdbc:h2:file:" + base, "sa", "");
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE mind_decisions, food_memories, colonist_minds");
            statement.executeUpdate("UPDATE world_metadata SET schema_version = 12");
        }

        WorldSnapshot loaded = repository.load(file);
        Colonist loadedFirst = loaded.colony().colonists().getFirst();
        assertEquals(MindState.EMPTY, loadedFirst.mind());
        assertEquals(before.colony().colonists().getFirst().scarcity(), loadedFirst.scarcity());
        assertEquals(before.colony().piles(), loaded.colony().piles());
        repository.save(file, loaded);
        assertEquals(loaded, repository.load(file));
    }

    @Test
    void schemaThirteenKeepsTheMindAndStartsWithNoIdentificationOrRepression() throws Exception {
        WorldState world = rationWorld();
        world.advanceTicks(14);
        WorldSnapshot before = world.snapshot();
        assertNotNull(first(world).mind().ration());
        assertEquals(MindState.Dynamics.EMPTY, first(world).mind().dynamics());
        Path base = directory.resolve("version-13");
        Path file = Path.of(base + ".mv.db");
        repository.save(file, before);
        try (var connection = DriverManager.getConnection("jdbc:h2:file:" + base, "sa", "");
                var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE colonist_minds DROP COLUMN repression_tick, substitution_cell, "
                    + "identification_figure, identification_tick");
            statement.executeUpdate("UPDATE world_metadata SET schema_version = 13");
        }
        assertEquals(before, repository.load(file));
        repository.save(file, before);
        assertEquals(before, repository.load(file));
    }

    @Test
    void anActiveSubstitutionAndAnIdentificationSurviveSavingAndLoading() {
        Cell bush = new Cell(7, 2);
        var dynamics = new MindState.Dynamics(1, null, 2, 2);
        var mind = new MindState(List.of(), MindState.EMPTY.duty(), 0, 0, null, null, null, dynamics);
        var scarcity = new ScarcityMemory(List.of(), Map.of(2L, 2), null, 1);
        var first = new Colonist(1, "Alba", new Cell(1, 2), Role.FREE, null, 0, Job.IDLE, 0, MAX_HEALTH,
                Job.IDLE, Map.of(), 0, 0, scarcity, mind);
        var second = new Colonist(2, "Bruno", new Cell(13, 10), Role.FREE, 0, Job.IDLE);
        var colony = new ColonySnapshot(Map.of(), Map.of(bush, new Bush(true, 4)), Map.of(), Map.of(), List.of(),
                List.of(first, second));
        WorldState world = restore(3, colony);
        world.advanceTicks(1);
        assertEquals(bush, first(world).mind().dynamics().substitutionTarget());
        assertSameContinuation(world, "retorno", 10);
        assertEquals(0, first(world).mind().dynamics().repressionTick());
        assertEquals(2, first(world).mind().dynamics().identificationFigure());
    }

    private void assertSameContinuation(WorldState world, String name, int ticks) {
        Path path = directory.resolve(name + ".mv.db");
        WorldSnapshot before = world.snapshot();
        repository.save(path, before);
        WorldSnapshot loaded = repository.load(path);
        assertEquals(before, loaded);
        WorldState resumed = WorldState.restore(loaded);
        world.advanceTicks(ticks);
        resumed.advanceTicks(ticks);
        assertEquals(world.snapshot(), resumed.snapshot());
    }

    private static WorldState rationWorld() {
        var scarcity = new ScarcityMemory(List.of(), Map.of(), null, -1);
        var first = new Colonist(1, "Alba", new Cell(1, 2), Role.FREE, null, 0, Job.IDLE, 359,
                MAX_HEALTH, Job.IDLE, Map.of(), 0, 0, scarcity);
        var second = new Colonist(2, "Bruno", new Cell(4, 2), Role.FREE, null, 0, Job.IDLE, 359, MAX_HEALTH, Job.IDLE);
        var bushes = Map.of(new Cell(7, 2), new Bush(false, 4));
        var piles = Map.of(new Cell(2, 2), new ItemStack(Resource.FOOD, 1));
        return restore(new ColonySnapshot(Map.of(), bushes, piles, Map.of(), List.of(), List.of(first, second)));
    }

    private static WorldState restore(ColonySnapshot colony) {
        return restore(0, colony);
    }

    private static WorldState restore(long tick, ColonySnapshot colony) {
        var terrain = new MapSnapshot(16, 12, Collections.nCopies(16 * 12, Terrain.GRASS));
        return WorldState.restore(new WorldSnapshot("Mente", tick, 4, SEED, SEED, 1, terrain, List.of(), colony));
    }

    private static Colonist first(WorldState world) {
        return world.snapshot().colony().colonists().getFirst();
    }
}
