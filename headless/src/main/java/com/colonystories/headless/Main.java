package com.colonystories.headless;

import com.colonystories.persistence.H2SaveRepository;
import com.colonystories.persistence.SaveException;
import com.colonystories.persistence.SaveRepository;
import com.colonystories.simulation.Terrain;
import com.colonystories.simulation.WorldCommand;
import com.colonystories.simulation.WorldSnapshot;
import com.colonystories.simulation.WorldState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        try {
            run(args);
        } catch (IllegalArgumentException | SaveException | IOException failure) {
            System.err.println("Error: " + failure.getMessage());
            System.exit(1);
        }
    }

    private static void run(String[] args) throws IOException {
        SaveRepository repository = new H2SaveRepository();
        String command = args.length == 0 ? "demo" : args[0];
        switch (command) {
            case "demo" -> {
                requireCount(args, 0, 1);
                Path file = Files.createTempDirectory("colony-stories-").resolve("demo.mv.db");
                WorldState world = newWorld(42, 100);
                WorldSnapshot captured = world.snapshot();
                repository.save(file, captured);
                WorldState restored = WorldState.restore(repository.load(file));
                world.advanceTicks(10);
                restored.advanceTicks(10);
                if (!world.snapshot().equals(restored.snapshot())) {
                    throw new IllegalStateException("La continuación difiere después de cargar");
                }
                print(file, captured);
                System.out.println("H2: guardado, carga y continuación hasta tick 110 verificados.");
            }
            case "new" -> {
                requireCount(args, 2, 4);
                Path file = Path.of(args[1]);
                if (Files.exists(file)) {
                    throw new IllegalArgumentException("La partida ya existe; usar resume o elegir otro archivo");
                }
                long seed = args.length > 2 ? Long.parseLong(args[2]) : 42;
                long ticks = args.length > 3 ? Long.parseLong(args[3]) : 100;
                WorldState world = newWorld(seed, ticks);
                WorldSnapshot snapshot = world.snapshot();
                repository.save(file, snapshot);
                print(file, snapshot);
            }
            case "resume" -> {
                requireCount(args, 3, 3);
                Path file = Path.of(args[1]);
                WorldState world = WorldState.restore(repository.load(file));
                world.advanceTicks(Long.parseLong(args[2]));
                WorldSnapshot snapshot = world.snapshot();
                repository.save(file, snapshot);
                print(file, snapshot);
            }
            case "inspect" -> {
                requireCount(args, 2, 2);
                Path file = Path.of(args[1]);
                print(file, repository.load(file));
            }
            default -> throw new IllegalArgumentException("Comandos: demo | new <archivo.mv.db> [semilla] [ticks]"
                    + " | resume <archivo.mv.db> <ticks> | inspect <archivo.mv.db>");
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

    private static void requireCount(String[] args, int minimum, int maximum) {
        if (args.length < minimum || args.length > maximum) {
            throw new IllegalArgumentException("Cantidad de argumentos inválida; ejecutar sin argumentos para la demo");
        }
    }

    private static void print(Path file, WorldSnapshot snapshot) {
        System.out.println("Partida: " + file.toAbsolutePath().normalize());
        System.out.println("Mundo: " + snapshot.name());
        System.out.println("Tick: " + snapshot.tick() + " | Mapa: " + snapshot.map().width()
                + "x" + snapshot.map().height() + " | Semilla: " + snapshot.generationSeed());
        System.out.println("Órdenes técnicas pendientes: " + snapshot.pendingCommands().size());
    }
}
