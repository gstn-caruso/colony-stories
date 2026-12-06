package com.colonystories.usecases.colonies

import com.colonystories.usecases.UseCase
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.content.InitialContent
import com.colonystories.usecases.saves.SaveException
import com.colonystories.usecases.saves.SaveRepository
import com.colonystories.usecases.saves.SaveRepository.EditSession
import com.colonystories.usecases.saves.SaveRepository.SavedColony
import java.nio.file.Path

/** Colony lifecycle workflows. Storage format and discovery remain repository responsibilities. */
object Colonies {
    val CREATE = UseCases.Command<Founding, ActiveColony>("colonies.create")
    val LIST_SAVED = UseCases.Key<Path, List<SavedColony>>("colonies.listSaved")
    val OPEN = UseCases.Command<Path, ActiveColony>("colonies.open")
    val SAVE = UseCases.Command<SaveRequest, Unit>("colonies.save")
    val SNAPSHOT = UseCases.Key<WorldState, WorldSnapshot>("colonies.snapshot")
    val MENU_ILLUSTRATION = UseCases.Key<Unit, WorldSnapshot>("colonies.menuIllustration")

    fun register(useCases: UseCases, repository: SaveRepository, content: InitialContent) {
        useCases.register(CREATE, Create(repository, content))
        useCases.register(LIST_SAVED, repository::colonies)
        useCases.register(OPEN) { file ->
            openForEditing(repository, file) { edit ->
                val snapshot = edit.load()
                if (snapshot.colony == null)
                    throw SaveException("Esta partida es un escenario técnico.")
                WorldState.restore(snapshot)
            }
        }
        useCases.register(SAVE) { it.edit.save(it.snapshot) }
        useCases.register(SNAPSHOT, WorldState::snapshot)
        useCases.register(MENU_ILLUSTRATION, MenuIllustration(content))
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

    class ActiveColony(val world: WorldState, val edit: EditSession) : AutoCloseable {
        override fun close() = edit.close()
    }

    data class SaveRequest(val edit: EditSession, val snapshot: WorldSnapshot)

    private class Create(
        private val repository: SaveRepository,
        private val content: InitialContent,
    ) : UseCase<Founding, ActiveColony> {
        override fun execute(input: Founding): ActiveColony = openForEditing(repository, repository.newFile(input.directory)) {
            val catalog = content.load()
            when (input.scenario) {
                Scenario.CLEARING -> WorldState.newColony(input.name, input.seed, catalog)
                Scenario.EXPANDED -> WorldState.newExpandedColony(input.name, input.seed, catalog = catalog)
            }
        }
    }

    private inline fun openForEditing(
        repository: SaveRepository,
        file: Path,
        world: (EditSession) -> WorldState,
    ): ActiveColony {
        val edit = repository.openForEditing(file)
        try {
            return ActiveColony(world(edit), edit)
        } catch (failure: Throwable) {
            edit.use { throw failure }
        }
    }
}
