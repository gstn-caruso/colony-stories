package com.colonystories.headless

import com.colonystories.persistence.H2SaveRepository
import com.colonystories.persistence.SaveException
import com.colonystories.scenarios.TechnicalScenarios
import com.colonystories.simulation.WorldSnapshot
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    try {
        runCommand(args)
    } catch (failure: Exception) {
        when (failure) {
            is IllegalArgumentException,
            is SaveException,
            is IOException -> {
                System.err.println("Error: ${failure.message}")
                exitProcess(1)
            }
            else -> throw failure
        }
    }
}

private fun runCommand(args: Array<String>) {
    val repository = H2SaveRepository()
    when (args.firstOrNull() ?: "demo") {
        "demo" -> {
            requireCount(args, 0..1)
            val file = Files.createTempDirectory("colony-stories-").resolve("demo.mv.db")
            val captured = TechnicalScenarios.VerifyRoundTrip(repository).execute(file)
            print(file, captured)
            println("H2: guardado, carga y continuación hasta tick 110 verificados.")
        }
        "new" -> {
            requireCount(args, 2..4)
            val file = Path(args[1])
            val request =
                TechnicalScenarios.CreateRequest(
                    file = file,
                    seed = args.getOrElse(2) { "42" },
                    ticks = args.getOrElse(3) { "100" },
                )
            print(file, TechnicalScenarios.Create(repository).execute(request))
        }
        "resume" -> {
            requireCount(args, 3..3)
            val file = Path(args[1])
            val request = TechnicalScenarios.ResumeRequest(file, args[2])
            print(file, TechnicalScenarios.Resume(repository).execute(request))
        }
        "inspect" -> {
            requireCount(args, 2..2)
            val file = Path(args[1])
            print(file, TechnicalScenarios.Inspect(repository).execute(file))
        }
        "benchmark-mvp" -> {
            requireCount(args, 1..2)
            val directory = args.getOrNull(1)?.let { Path(it) }
                ?: Files.createTempDirectory("colony-benchmark-")
            MvpBenchmark.run(directory, repository)
        }
        "crisis-comida" -> {
            requireCount(args, 1..1)
            val comparison = FoodCrisis.run(repository)
            val report = FoodCrisisReport.write(comparison, Path("headless/build/reports/crisis-comida"))
            println("H2: mismo estado tras cargar y hasta el tick ${comparison.lastTick}.")
            println("Crónica: ${report.toAbsolutePath().normalize()}")
        }
        else ->
            throw IllegalArgumentException(
                "Comandos: demo | new <archivo.mv.db> [semilla] [ticks]" +
                    " | resume <archivo.mv.db> <ticks> | inspect <archivo.mv.db>" +
                    " | benchmark-mvp [directorio] | crisis-comida"
            )
    }
}

private fun requireCount(args: Array<String>, counts: IntRange) {
    require(args.size in counts) {
        "Cantidad de argumentos inválida; ejecutar sin argumentos para la demo"
    }
}

private fun print(file: Path, snapshot: WorldSnapshot) {
    println("Partida: ${file.toAbsolutePath().normalize()}")
    println("Mundo: ${snapshot.name}")
    println(
        "Tick: ${snapshot.tick} | Mapa: ${snapshot.map.width}x${snapshot.map.height} | Semilla: ${snapshot.generationSeed}"
    )
    println("Órdenes técnicas pendientes: ${snapshot.pendingCommands.size}")
}
