package com.colonystories.scenarios

import com.colonystories.UseCase
import com.colonystories.persistence.SaveRepository
import com.colonystories.simulation.Terrain
import com.colonystories.simulation.WorldCommand
import com.colonystories.simulation.WorldSnapshot
import com.colonystories.simulation.WorldState
import java.nio.file.Path
import kotlin.io.path.exists

/** Technical scenario workflows used by the command-line entry point. */
object TechnicalScenarios {
    data class CreateRequest(val file: Path, val seed: String, val ticks: String)

    data class ResumeRequest(val file: Path, val ticks: String)

    class Create(private val repository: SaveRepository) : UseCase<CreateRequest, WorldSnapshot> {
        override fun execute(input: CreateRequest): WorldSnapshot {
            require(!input.file.exists()) {
                "La partida ya existe; usar resume o elegir otro archivo"
            }
            val snapshot = newWorld(input.seed.toLong(), input.ticks.toLong()).snapshot()
            repository.save(input.file, snapshot)
            return snapshot
        }
    }

    class Resume(private val repository: SaveRepository) : UseCase<ResumeRequest, WorldSnapshot> {
        override fun execute(input: ResumeRequest): WorldSnapshot {
            val world = WorldState.restore(repository.load(input.file))
            world.advanceTicks(input.ticks.toLong())
            val snapshot = world.snapshot()
            repository.save(input.file, snapshot)
            return snapshot
        }
    }

    class Inspect(private val repository: SaveRepository) : UseCase<Path, WorldSnapshot> {
        override fun execute(input: Path): WorldSnapshot = repository.load(input)
    }

    class VerifyRoundTrip(private val repository: SaveRepository) : UseCase<Path, WorldSnapshot> {
        override fun execute(input: Path): WorldSnapshot {
            val world = newWorld(seed = 42, ticks = 100)
            val captured = world.snapshot()
            repository.save(input, captured)
            val restored = WorldState.restore(repository.load(input))
            world.advanceTicks(10)
            restored.advanceTicks(10)
            check(world.snapshot() == restored.snapshot()) {
                "La continuación difiere después de cargar"
            }
            return captured
        }
    }

    private fun newWorld(seed: Long, ticks: Long): WorldState {
        require(ticks >= 0) { "Los ticks no pueden ser negativos" }
        val world = WorldState.create("Primera colonia", 16, 16, seed)
        world.schedule(Math.addExact(ticks, 5), WorldCommand.SetTerrain(1, 1, Terrain.STONE))
        world.advanceTicks(ticks)
        return world
    }
}
