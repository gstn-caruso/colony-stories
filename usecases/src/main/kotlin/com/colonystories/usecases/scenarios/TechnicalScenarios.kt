package com.colonystories.usecases.scenarios

import com.colonystories.usecases.UseCase
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCommand
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.content.InitialContent
import com.colonystories.usecases.saves.SaveRepository
import java.nio.file.Path

/** Technical scenario workflows used by the command-line entry point. */
object TechnicalScenarios {
    data class CreateRequest(val file: Path, val seed: String, val ticks: String)

    data class ResumeRequest(val file: Path, val ticks: String)

    class Create(
        private val repository: SaveRepository,
        private val content: InitialContent,
    ) : UseCase<CreateRequest, WorldSnapshot> {
        override fun execute(input: CreateRequest): WorldSnapshot =
            repository.openForEditing(input.file).use { edit ->
                require(!repository.exists(edit.file)) {
                    "La partida ya existe; usar resume o elegir otro archivo"
                }
                val snapshot = newWorld(input.seed.toLong(), input.ticks.toLong(), content.load()).snapshot()
                edit.save(snapshot)
                snapshot
            }
    }

    class Resume(private val repository: SaveRepository) : UseCase<ResumeRequest, WorldSnapshot> {
        override fun execute(input: ResumeRequest): WorldSnapshot =
            repository.openForEditing(input.file).use { edit ->
                val world = WorldState.restore(edit.load())
                world.advanceTicks(input.ticks.toLong())
                val snapshot = world.snapshot()
                edit.save(snapshot)
                snapshot
            }
    }

    class Inspect(private val repository: SaveRepository) : UseCase<Path, WorldSnapshot> {
        override fun execute(input: Path): WorldSnapshot = repository.load(input)
    }

    class VerifyRoundTrip(
        private val repository: SaveRepository,
        private val content: InitialContent,
    ) : UseCase<Path, WorldSnapshot> {
        override fun execute(input: Path): WorldSnapshot =
            repository.openForEditing(input).use { edit ->
                val world = newWorld(seed = 42, ticks = 100, catalog = content.load())
                val captured = world.snapshot()
                edit.save(captured)
                val restored = WorldState.restore(edit.load())
                world.advanceTicks(10)
                restored.advanceTicks(10)
                check(world.snapshot() == restored.snapshot()) {
                    "La continuación difiere después de cargar"
                }
                captured
            }
    }

    private fun newWorld(seed: Long, ticks: Long, catalog: ContentCatalog): WorldState {
        require(ticks >= 0) { "Los ticks no pueden ser negativos" }
        val template = catalog.scenarios.getValue(ContentCatalog.Scenario.TECHNICAL)
        val world = WorldState.create("Primera colonia", template.width, template.height, seed, catalog)
        world.schedule(Math.addExact(ticks, 5), WorldCommand.SetTerrain(minOf(1, template.width - 1), minOf(1, template.height - 1), Terrain.STONE))
        world.advanceTicks(ticks)
        return world
    }
}
