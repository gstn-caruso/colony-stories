package com.colonystories.colonies;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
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

    public static final UseCases.Key<Founding, Founded> CREATE = new UseCases.Key<>("colonies.create");
    public static final UseCases.Key<Path, List<Saved>> LIST_SAVED = new UseCases.Key<>("colonies.listSaved");
    public static final UseCases.Key<Path, WorldState> OPEN = new UseCases.Key<>("colonies.open");
    public static final UseCases.Key<SaveRequest, Void> SAVE = new UseCases.Key<>("colonies.save");
    public static final UseCases.Key<WorldState, WorldSnapshot> SNAPSHOT = new UseCases.Key<>("colonies.snapshot");
    public static final UseCases.Key<Void, WorldSnapshot> MENU_ILLUSTRATION = new UseCases.Key<>("colonies.menuIllustration");

    public static void register(UseCases useCases, SaveRepository repository, Catalog catalog) {
        useCases.register(CREATE, new Create());
        useCases.register(LIST_SAVED, new ListSaved(catalog));
        useCases.register(OPEN, new Open(repository));
        useCases.register(SAVE, new Save(repository));
        useCases.register(SNAPSHOT, WorldState::snapshot);
        useCases.register(MENU_ILLUSTRATION, new MenuIllustration());
    }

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
