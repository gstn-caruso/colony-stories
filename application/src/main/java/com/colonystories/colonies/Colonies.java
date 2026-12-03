package com.colonystories.colonies;

import com.colonystories.UseCase;
import com.colonystories.persistence.SaveException;
import com.colonystories.persistence.SaveRepository;
import com.colonystories.simulation.WorldSnapshot;
import com.colonystories.simulation.WorldState;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Colony lifecycle workflows; storage format and discovery remain repository responsibilities. */
public final class Colonies {
    private Colonies() {}

    public record Founding(String name, long seed, Path directory) {}

    public record Founded(WorldState world, Path file) {}

    public record Saved(Path file, String name, Instant savedAt) {}

    public record SaveRequest(Path file, WorldSnapshot snapshot) {}

    @FunctionalInterface
    public interface Catalog {
        List<Saved> colonies(Path directory);
    }

    public static final class Create implements UseCase<Founding, Founded> {
        @Override
        public Founded execute(Founding input) {
            WorldState world = WorldState.newColony(input.name(), input.seed());
            Path file = input.directory().resolve(UUID.randomUUID() + ".mv.db");
            return new Founded(world, file);
        }
    }

    public record ListSaved(Catalog catalog) implements UseCase<Path, List<Saved>> {
        @Override
        public List<Saved> execute(Path directory) {
            return catalog.colonies(directory);
        }
    }

    public record Open(SaveRepository repository) implements UseCase<Path, WorldState> {
        @Override
        public WorldState execute(Path file) {
            WorldSnapshot snapshot = repository.load(file);
            if (snapshot.colony() == null) {
                throw new SaveException("Esta partida es un escenario técnico.");
            }
            return WorldState.restore(snapshot);
        }
    }

    public record Save(SaveRepository repository) implements UseCase<SaveRequest, Void> {
        @Override
        public Void execute(SaveRequest input) {
            repository.save(input.file(), input.snapshot());
            return null;
        }
    }
}
