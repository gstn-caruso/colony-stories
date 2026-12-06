package com.colonystories.headless.benchmark

import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.content.InitialContent
import com.colonystories.usecases.saves.AutosaveInterval
import com.colonystories.usecases.saves.SaveRepository
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.Locale
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordedFrame
import jdk.jfr.consumer.RecordingFile
import kotlin.math.ceil
import kotlin.system.measureNanoTime

/** Mide los ticks y las escrituras periódicas, y verifica el estado final al recuperar. */
internal object MvpBenchmark {
    private const val WARMUP_TICKS = 120
    private const val MEASURED_TICKS = 600
    private const val REPETITIONS = 3
    private const val SEED = 42L

    fun run(directory: Path, repository: SaveRepository, content: InitialContent) {
        Files.createDirectories(directory)
        val output = Files.createTempDirectory(directory, "mvp-")
        val memory = ManagementFactory.getPlatformMXBean(ThreadMXBean::class.java)
        check(memory.isThreadAllocatedMemorySupported) { "El JDK no mide asignaciones por hilo" }
        memory.isThreadAllocatedMemoryEnabled = true
        val threadId = Thread.currentThread().threadId()
        println("Mapa 128 × 128 | semilla $SEED | $REPETITIONS × $MEASURED_TICKS ticks | calentamiento $WARMUP_TICKS ticks")
        println("JVM ${Runtime.version()} | ${System.getProperty("os.name")} ${System.getProperty("os.arch")}")
        println("Guardados y perfiles: ${output.toAbsolutePath()}")

        val catalog = content.load()
        for (population in listOf(2, 12, 20, 32)) {
            val initial = prepare(population, catalog)
            val timings = LongArray(REPETITIONS * MEASURED_TICKS)
            var allocation = 0L
            var final: WorldSnapshot? = null
            repeat(REPETITIONS) { repetition ->
                val world = WorldState.restore(initial)
                world.advanceTicks(WARMUP_TICKS.toLong())
                val memoryBefore = memory.getThreadAllocatedBytes(threadId)
                repeat(MEASURED_TICKS) { tick ->
                    val start = System.nanoTime()
                    world.advanceTicks(1)
                    timings[repetition * MEASURED_TICKS + tick] = System.nanoTime() - start
                }
                allocation += memory.getThreadAllocatedBytes(threadId) - memoryBefore
                val state = world.snapshot()
                check(final == null || final == state) { "El escenario $population dejó de ser determinista" }
                final = state
            }
            val file = output.resolve("colonia-$population.mv.db")
            val recordedState = checkNotNull(final)
            val autosave = AutosaveInterval()
            val saves = measureAutosaves(initial, recordedState, file, repository, autosave)
            timings.sort()
            val median = (timings[(timings.size - 1) / 2] + timings[timings.size / 2]) / 2.0
            val p95 = timings[ceil(timings.size * .95).toInt() - 1] / 1_000_000.0
            val mean = timings.average() / 1_000_000.0
            println(String.format(
                Locale.ROOT,
                "%2d habitantes | mediana %.3f ms | p95 %.3f ms | media %.3f ms | %d bytes/tick | H2 %d bytes",
                population, median / 1_000_000.0, p95, mean, allocation / timings.size, Files.size(file),
            ))
            println(String.format(
                Locale.ROOT, "   H2 cada %d ticks | %d escrituras | p95 %.3f ms",
                autosave.ticks, saves.size, saves[ceil(saves.size * .95).toInt() - 1] / 1_000_000.0,
            ))
            println("   JFR: ${profile(initial, output.resolve("colonia-$population.jfr"))}")
        }
    }

    private fun measureAutosaves(
        initial: WorldSnapshot,
        expected: WorldSnapshot,
        file: Path,
        repository: SaveRepository,
        autosave: AutosaveInterval,
    ): List<Long> {
        val world = WorldState.restore(initial)
        world.advanceTicks(WARMUP_TICKS.toLong())
        var state = world.snapshot()
        repository.save(file, state)
        val timings = mutableListOf<Long>()
        while (state.tick < expected.tick) {
            val untilCheckpoint = autosave.untilNext(state.tick)
            val ticks = minOf(untilCheckpoint, expected.tick - state.tick)
            world.advanceTicks(ticks)
            state = world.snapshot()
            if (ticks == untilCheckpoint) timings.add(measureNanoTime { repository.save(file, state) })
            else repository.save(file, state)
        }
        check(state == expected && repository.load(file) == expected) {
            "La colonia ${expected.name} cambió durante la medición del autoguardado."
        }
        return timings.sorted()
    }

    private fun prepare(population: Int, catalog: ContentCatalog): WorldSnapshot {
        val world = WorldState.newExpandedColony("Medición M6 · $population habitantes", SEED, population, catalog)
        val camp = Cell(64, 64)
        val colony = world.colony()
        val coop = colony.place(BuildingType.COOP, camp.plus(3, 1), 0)
        val shelter = colony.place(BuildingType.CABIN, camp.plus(-5, 1), 0)
        for (attempt in 1..50) {
            if (colony.snapshot().buildings.all { it.complete }) break
            world.advanceTicks(12)
        }
        val state = colony.snapshot()
        check(state.buildings.all { it.complete }) {
            "El escenario $population no terminó el gallinero $coop y la cabaña $shelter: ${state.buildings}"
        }
        check(colony.setDoorOpen(coop, true))
        check(state.hens.size == 2)
        for (cell in colony.snapshot().bushes.keys) colony.markBush(cell, true)
        for (cell in colony.snapshot().rocks.keys) colony.markRock(cell, true)
        for (cell in colony.snapshot().trees.keys) {
            if (camp.distanceTo(cell) <= 21) colony.markTree(cell, true)
        }
        for (dx in -4..4) {
            for (dy in -3..-1) colony.plant(camp.plus(dx, dy), FoodPlot.Kind.VEGETABLE)
            for (dy in 5..7) colony.addStockpile(camp.plus(dx, dy), Stockpile.WOOD)
            colony.addStockpile(camp.plus(dx, 4), Stockpile.ANY)
        }

        return world.snapshot()
    }

    private fun profile(initial: WorldSnapshot, file: Path): String {
        val world = WorldState.restore(initial)
        world.advanceTicks(WARMUP_TICKS.toLong())
        val threadId = Thread.currentThread().threadId()
        Recording().use { recording ->
            recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(2)).withStackTrace()
            recording.start()
            world.advanceTicks(MEASURED_TICKS.toLong())
            recording.stop()
            recording.dump(file)
        }
        val samples = mutableMapOf<String, Int>()
        RecordingFile(file).use { events ->
            while (events.hasMoreEvents()) {
                val event = events.readEvent()
                if (event.getThread("sampledThread").javaThreadId != threadId) continue
                val frames = event.stackTrace?.frames ?: continue
                val system = systemOf(frames)
                samples[system] = samples.getOrDefault(system, 0) + 1
            }
        }
        val total = samples.values.sum()
        if (total == 0) return "sin muestras en el hilo de simulación"
        val breakdown = samples.entries.sortedByDescending { it.value }.joinToString(", ") { (system, count) ->
            String.format(Locale.ROOT, "%s %.1f %%", system, 100.0 * count / total)
        }
        return "$total muestras · $breakdown"
    }

    private fun systemOf(frames: List<RecordedFrame>): String {
        val classes = frames.map { it.method.type.name }
        return when {
            classes.any { it.startsWith("com.colonystories.simulation.navigation.") } -> "rutas"
            classes.any { it.startsWith("com.colonystories.simulation.animals.Flock") } -> "animales"
            classes.any { it.startsWith("com.colonystories.simulation.economy.") } -> "economía"
            classes.any { it.startsWith("com.colonystories.simulation.colonists.mind.MindState") ||
                it.startsWith("com.colonystories.simulation.colonists.food.RationDecision") } -> "decisiones"
            classes.any { it.startsWith("com.colonystories.simulation.world.WorldCalendar") } -> "calendario"
            classes.any { it == "com.colonystories.simulation.colony.Colony" } -> "colonos y obras"
            else -> "resto"
        }
    }
}
