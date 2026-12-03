package com.colonystories.headless;

import com.colonystories.scenarios.TechnicalScenarios;
import com.colonystories.persistence.H2SaveRepository;
import com.colonystories.persistence.SaveException;
import com.colonystories.persistence.SaveRepository;
import com.colonystories.simulation.WorldSnapshot;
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
                WorldSnapshot captured = new TechnicalScenarios.VerifyRoundTrip(repository).execute(file);
                print(file, captured);
                System.out.println("H2: guardado, carga y continuación hasta tick 110 verificados.");
            }
            case "new" -> {
                requireCount(args, 2, 4);
                Path file = Path.of(args[1]);
                String seed = args.length > 2 ? args[2] : "42";
                String ticks = args.length > 3 ? args[3] : "100";
                WorldSnapshot snapshot = new TechnicalScenarios.Create(repository)
                        .execute(new TechnicalScenarios.CreateRequest(file, seed, ticks));
                print(file, snapshot);
            }
            case "resume" -> {
                requireCount(args, 3, 3);
                Path file = Path.of(args[1]);
                WorldSnapshot snapshot = new TechnicalScenarios.Resume(repository)
                        .execute(new TechnicalScenarios.ResumeRequest(file, args[2]));
                print(file, snapshot);
            }
            case "inspect" -> {
                requireCount(args, 2, 2);
                Path file = Path.of(args[1]);
                print(file, new TechnicalScenarios.Inspect(repository).execute(file));
            }
            default -> throw new IllegalArgumentException("Comandos: demo | new <archivo.mv.db> [semilla] [ticks]"
                    + " | resume <archivo.mv.db> <ticks> | inspect <archivo.mv.db>");
        }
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
