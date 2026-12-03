package com.colonystories.scenarios;

import com.colonystories.UseCase;

import com.colonystories.persistence.SaveRepository;
import com.colonystories.simulation.Terrain;
import com.colonystories.simulation.WorldCommand;
import com.colonystories.simulation.WorldSnapshot;
import com.colonystories.simulation.WorldState;
import java.nio.file.Files;
import java.nio.file.Path;

/** Technical scenario workflows used by the command-line entry point. */
public final class TechnicalScenarios {
    private TechnicalScenarios() {}

    public record CreateRequest(Path file, String seed, String ticks) {}

    public record ResumeRequest(Path file, String ticks) {}

    public record Create(SaveRepository repository) implements UseCase<CreateRequest, WorldSnapshot> {
        @Override
        public WorldSnapshot execute(CreateRequest input) {
            if (Files.exists(input.file())) {
                throw new IllegalArgumentException("La partida ya existe; usar resume o elegir otro archivo");
            }
            long seed = Long.parseLong(input.seed());
            long ticks = Long.parseLong(input.ticks());
            WorldSnapshot snapshot = newWorld(seed, ticks).snapshot();
            repository.save(input.file(), snapshot);
            return snapshot;
        }
    }

    public record Resume(SaveRepository repository) implements UseCase<ResumeRequest, WorldSnapshot> {
        @Override
        public WorldSnapshot execute(ResumeRequest input) {
            WorldState world = WorldState.restore(repository.load(input.file()));
            world.advanceTicks(Long.parseLong(input.ticks()));
            WorldSnapshot snapshot = world.snapshot();
            repository.save(input.file(), snapshot);
            return snapshot;
        }
    }

    public record Inspect(SaveRepository repository) implements UseCase<Path, WorldSnapshot> {
        @Override
        public WorldSnapshot execute(Path file) {
            return repository.load(file);
        }
    }

    public record VerifyRoundTrip(SaveRepository repository) implements UseCase<Path, WorldSnapshot> {
        @Override
        public WorldSnapshot execute(Path file) {
            WorldState world = newWorld(42, 100);
            WorldSnapshot captured = world.snapshot();
            repository.save(file, captured);
            WorldState restored = WorldState.restore(repository.load(file));
            world.advanceTicks(10);
            restored.advanceTicks(10);
            if (!world.snapshot().equals(restored.snapshot())) {
                throw new IllegalStateException("La continuación difiere después de cargar");
            }
            return captured;
        }
    }

    private static WorldState newWorld(long seed, long ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("Los ticks no pueden ser negativos");
        }
        WorldState world = WorldState.create("Primera colonia", 16, 16, seed);
        world.schedule(Math.addExact(ticks, 5), new WorldCommand.SetTerrain(1, 1, Terrain.STONE));
        world.advanceTicks(ticks);
        return world;
    }
}
