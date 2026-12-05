package com.colonystories.colonies

import com.colonystories.UseCase
import com.colonystories.UseCases
import com.colonystories.persistence.SaveException
import com.colonystories.persistence.SaveRepository
import com.colonystories.simulation.WorldSnapshot
import com.colonystories.simulation.WorldState
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/** Colony lifecycle workflows. Storage format and discovery remain repository responsibilities. */
object Colonies {
    val CREATE = UseCases.Key<Founding, Founded>("colonies.create")
    val LIST_SAVED = UseCases.Key<Path, List<Saved>>("colonies.listSaved")
    val OPEN = UseCases.Key<Path, WorldState>("colonies.open")
    val SAVE = UseCases.Key<SaveRequest, Unit>("colonies.save")
    val SNAPSHOT = UseCases.Key<WorldState, WorldSnapshot>("colonies.snapshot")
    val MENU_ILLUSTRATION = UseCases.Key<Unit, WorldSnapshot>("colonies.menuIllustration")

    fun register(useCases: UseCases, repository: SaveRepository, catalog: Catalog) {
        useCases.register(CREATE, Create())
        useCases.register(LIST_SAVED, catalog::colonies)
        useCases.register(OPEN) { file ->
            val snapshot = repository.load(file)
            if (snapshot.colony == null)
                throw SaveException("Esta partida es un escenario técnico.")
            WorldState.restore(snapshot)
        }
        useCases.register(SAVE) { repository.save(it.file, it.snapshot) }
        useCases.register(SNAPSHOT, WorldState::snapshot)
        useCases.register(MENU_ILLUSTRATION, MenuIllustration())
    }

    enum class Scenario(val label: String) {
        CLEARING("Claro inicial · 2 habitantes"),
        EXPANDED("Colonia ampliada · 12 habitantes"),
    }

    data class Founding(
        val name: String,
        val seed: Long,
        val directory: Path,
        val scenario: Scenario = Scenario.CLEARING,
    )

    data class Founded(val world: WorldState, val file: Path)

    data class Saved(val file: Path, val name: String, val savedAt: Instant)

    data class SaveRequest(val file: Path, val snapshot: WorldSnapshot)

    fun interface Catalog {
        fun colonies(directory: Path): List<Saved>
    }

    class Create : UseCase<Founding, Founded> {
        override fun execute(input: Founding): Founded {
            val world = when (input.scenario) {
                Scenario.CLEARING -> WorldState.newColony(input.name, input.seed)
                Scenario.EXPANDED -> WorldState.newExpandedColony(input.name, input.seed)
            }
            val file = input.directory.resolve("${UUID.randomUUID()}.mv.db")
            return Founded(world, file)
        }
    }
}
