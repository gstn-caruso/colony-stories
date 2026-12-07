package com.colonystories.persistence.h2

import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.*
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.Stockpile
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState.Companion.create
import com.colonystories.simulation.world.WorldState.Companion.newColony
import com.colonystories.simulation.world.WorldState.Companion.restore
import com.colonystories.usecases.saves.SaveException
import com.colonystories.usecases.saves.SaveRepository
import com.colonystories.usecases.saves.SaveRepository.SavedColony
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.Instant
import org.h2.api.Trigger
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

internal class H2SaveRepositoryTest {
    @TempDir var directory: Path? = null

    private val repository: SaveRepository = H2SaveRepository()

    @Test
    fun aDuplicateEditorLeavesTheFirstSessionOpenAcrossRepositoryInstances() {
        val saves = directory!!
        val file = saves.resolve("colonia.mv.db")
        val alias = Files.createDirectory(saves.resolve("subcarpeta")).resolve("../colonia.mv.db")
        val otherRepository = H2SaveRepository()
        val world = newColony("Bosque", 42)

        repository.openForEditing(file).use { edit ->
            val saved = world.snapshot()
            edit.save(saved)
            val failure = assertThrows(SaveException::class.java) { otherRepository.openForEditing(alias).close() }
            assertEquals("Esta partida está abierta en otra instancia. Cerrala y volvé a intentar", failure.message)
            assertThrows(SaveException::class.java) { otherRepository.save(file, saved) }
            assertEquals(saved, otherRepository.load(alias))
            assertEquals(file, otherRepository.colonies(saves).single().file)

            world.advanceTicks(1)
            edit.save(world.snapshot())
        }
        otherRepository.openForEditing(alias).use { assertEquals(world.snapshot(), it.load()) }
    }

    @Test
    @Throws(Exception::class)
    fun roundTripPersistsTheCompleteInitialStateToDisk() {
        val file = directory!!.resolve("una colonia/partida.mv.db")
        val world = create("Colonia con ñ", 16, 16, Long.MIN_VALUE)
        world.allocateEntityId()
        world.nextRandomInt(100)
        world.schedule(20, SetTerrain(2, 3, Terrain.STONE))
        world.advanceTicks(10)
        val expected = world.snapshot()

        repository.save(file, expected)

        assertTrue(Files.size(file) > 0)
        assertEquals(expected, repository.load(file))
    }

    @Test
    fun loadingMidScenarioPreservesTheContinuation() {
        val file = directory!!.resolve("continuacion.mv.db")
        val uninterrupted = create("Colonia", 8, 8, 42)
        uninterrupted.schedule(25, SetTerrain(1, 1, Terrain.WATER))
        uninterrupted.schedule(25, SetTerrain(1, 1, Terrain.STONE))
        uninterrupted.schedule(40, SetTerrain(0, 0, Terrain.GRASS))
        uninterrupted.advanceTicks(12)
        repository.save(file, uninterrupted.snapshot())
        val resumed = restore(repository.load(file))

        for (i in 0..49) {
            assertEquals(uninterrupted.nextRandomInt(100), resumed.nextRandomInt(100))
        }
        assertEquals(uninterrupted.allocateEntityId(), resumed.allocateEntityId())
        uninterrupted.advanceTicks(50)
        resumed.advanceTicks(50)
        assertEquals(uninterrupted.snapshot(), resumed.snapshot())
    }

    @Test
    fun replacingASnapshotDoesNotRetainOldCellsOrCommands() {
        val file = directory!!.resolve("reemplazo.mv.db")
        val larger = create("Anterior", 12, 12, 1)
        larger.schedule(100, SetTerrain(1, 1, Terrain.WATER))
        repository.save(file, larger.snapshot())
        val smaller = create("Nueva", 2, 3, 2)
        smaller.advanceTicks(3)

        repository.save(file, smaller.snapshot())

        assertEquals(smaller.snapshot(), repository.load(file))
    }

    @Test
    fun relocatingStacksKeepsTheirRowsAndLeavesUnchangedTerrainAlone() {
        val file = directory!!.resolve("traslado.mv.db")
        val source = Cell(2, 2)
        val destination = Cell(4, 2)
        val wood = ItemStack(Resource.WOOD, 2, id = 3)
        val otherWood = ItemStack(Resource.WOOD, 1, id = 4)
        fun state(tick: Long, first: ItemStack, second: ItemStack): WorldSnapshot {
            val people = listOf(
                Colonist(1, "Alba", Cell(1, 1), Role.HAUL, 0, Job.IDLE),
                Colonist(2, "Bruno", Cell(2, 1), Role.FREE, 0, Job.IDLE),
            )
            val colony = ColonySnapshot(
                emptyMap(), emptyMap(), mapOf(source to first, destination to second),
                emptyMap(), emptyList(), people,
            )
            return WorldSnapshot(
                "Traslado", tick, 5, 42, 42, 1,
                MapSnapshot(8, 8, List(64) { Terrain.GRASS }), emptyList(), colony,
            )
        }
        repository.save(file, state(0, wood, otherWood))
        rawConnection(file).use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("CREATE TABLE tracked_stack (id BIGINT PRIMARY KEY REFERENCES item_stacks(id))")
                sql.execute("INSERT INTO tracked_stack VALUES (3), (4)")
                sql.execute("CREATE TRIGGER untouched_map BEFORE UPDATE, DELETE ON map_cells FOR EACH ROW " +
                    "CALL \"${UnchangedMap::class.java.name}\"")
            }
        }

        val after = state(1, otherWood, wood)
        repository.save(file, after)
        assertEquals(after, repository.load(file))
    }

    class UnchangedMap : Trigger {
        override fun fire(connection: Connection, before: Array<Any?>?, after: Array<Any?>?) {
            throw SQLException("La grilla sin cambios no debe volver a escribirse")
        }
    }

    @Test
    @Throws(Exception::class)
    fun aFailureUpdatingAResourceRollsBackTheWholeSave() {
        val file = directory!!.resolve("atomica.mv.db")
        val repository = H2SaveRepository()
        val world = newColony("Anterior", 42)
        val original = world.snapshot()
        repository.save(file, original)
        val entries = repository.colonies(directory!!)
        assertEquals(file, entries.single().file)
        rawConnection(file).use { connection ->
            connection.createStatement().use { statement ->
                // Fail after applying the new world tick.
                statement.execute(
                    "ALTER TABLE colony_tiles ADD CONSTRAINT no_marks CHECK (marked IS NOT TRUE)"
                )
            }
        }
        world.advanceTicks(1)
        assertTrue(world.colony().markTree(original.colony!!.trees.keys.first(), true))

        assertThrows<SaveException>(
            SaveException::class.java,
            Executable { repository.save(file, world.snapshot()) },
        )

        assertEquals(original, repository.load(file))
        assertEquals(entries, repository.colonies(directory!!))
    }

    @ParameterizedTest
    @ValueSource(ints = [24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35])
    fun aLegacySaveStaysListedAndReadableIfTheFirstUpgradeSaveFails(schema: Int) {
        val file = directory!!.resolve("migracion.mv.db")
        val world = newColony("Anterior", 42)
        val original = world.snapshot()
        repository.save(file, original)
        rawConnection(file).use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("DROP TABLE lifetime_experience, personal_events, deceased")
                sql.execute("DROP TABLE person_ids CASCADE")
                sql.execute("ALTER TABLE work_assignments DROP COLUMN infant_id")
                sql.execute("DELETE FROM catalog_buildings WHERE id = 'CEMETERY'")
                sql.execute("ALTER TABLE households ADD FOREIGN KEY (first_id) REFERENCES colonists(id)")
                sql.execute("ALTER TABLE households ADD FOREIGN KEY (second_id) REFERENCES colonists(id)")
                if (schema < 35) sql.execute("DROP TABLE raid_proximity_damage")
                if (schema < 34) {
                    sql.execute("ALTER TABLE buildings DROP COLUMN teacher_slots")
                    sql.execute("ALTER TABLE colonists DROP COLUMN teaching_school_id")
                }
                if (schema < 33) {
                    sql.execute("ALTER TABLE buildings DROP COLUMN repair_slots")
                    sql.execute("ALTER TABLE colonists DROP COLUMN repair_workshop_id")
                    sql.execute("DELETE FROM catalog_buildings WHERE id = 'REPAIR_WORKSHOP'")
                    sql.execute("DELETE FROM catalog_professions WHERE id = 'REPAIR'")
                    val oldTasks = Action.entries.filterNot { it in listOf(Action.IDLE, Action.PICK_UP, Action.REPAIR_TRAIL) }
                        .joinToString(", ") { "'${it.name}'" }
                    sql.execute("ALTER TABLE work_assignments DROP CONSTRAINT work_assignments_task")
                    sql.execute("ALTER TABLE work_assignments ADD CHECK (task IN ($oldTasks))")
                    sql.execute("ALTER TABLE action_plans DROP CONSTRAINT action_plans_step")
                    sql.execute("ALTER TABLE action_plans ADD CHECK (step IN ($oldTasks, 'PICK_UP'))")
                }
                if (schema < 32) {
                    sql.execute("DROP TABLE army_recruits, resident_dates, households, settlement_population, colony_milestones")
                    sql.execute("ALTER TABLE colonists DROP COLUMN gender_name")
                    sql.execute("DELETE FROM catalog_buildings WHERE id IN ('FAMILY_HOME', 'SCHOOL')")
                    sql.execute("DELETE FROM catalog_professions WHERE id = 'TEACH'")
                }
                if (schema in 28..31) sql.execute("ALTER TABLE raid_soldiers DROP COLUMN interceptions")
                if (schema < 30) sql.execute("DROP TABLE trade_loaders")
                if (schema in 28..30) sql.execute("ALTER TABLE trade_conflict DROP COLUMN junco_dispatches")
                if (schema < 29) sql.execute("DROP TABLE trade_routes")
                if (schema < 28) {
                    sql.execute("DROP TABLE raid_route, raid_soldiers, trade_conflict_history, trade_conflict")
                    sql.execute("ALTER TABLE trade_pact DROP COLUMN (embargo_relief, removed_post_cell)")
                    sql.execute("ALTER TABLE trade_embargo DROP COLUMN early_reopened_tick")
                }
                if (schema == 26) {
                    sql.execute("ALTER TABLE trade_embargo DROP CONSTRAINT trade_embargo_deadline")
                    sql.execute("ALTER TABLE trade_embargo DROP COLUMN reopens_tick")
                } else if (schema < 26) {
                    sql.execute("DROP TABLE trade_embargo")
                    sql.execute("ALTER TABLE trade_pact DROP COLUMN (partner, agreed_rations, agreed_wood, travel_ticks)")
                    sql.execute("ALTER TABLE trade_votes DROP COLUMN partner")
                    sql.execute("ALTER TABLE trade_ballots DROP COLUMN fears_embargo")
                    if (schema == 24) {
                        sql.execute("DROP TABLE trade_neighbor_inventory")
                    } else {
                        sql.execute("ALTER TABLE trade_neighbor_inventory DROP COLUMN (junco_wood, junco_rations, valley_dispatched)")
                    }
                }
                sql.executeUpdate("UPDATE world_metadata SET schema_version = $schema")
                // La fecha de guardado se actualiza después del inventario y del resto de la partida.
                sql.execute("CREATE TRIGGER reject_save BEFORE UPDATE ON colony FOR EACH ROW " +
                    "CALL \"${RejectSave::class.java.name}\"")
            }
        }

        val entries = repository.colonies(directory!!)
        assertEquals(file, entries.single().file)
        val changed = repository.openForEditing(file).use { edit ->
            val legacy = edit.load()
            assertEquals(original, legacy)
            val resumed = restore(legacy)
            resumed.advanceTicks(1)
            assertTrue(resumed.colony().markTree(original.colony!!.trees.keys.first(), true))
            val snapshot = resumed.snapshot()
            assertThrows(SaveException::class.java) { edit.save(snapshot) }
            assertEquals(original, edit.load())
            snapshot
        }
        assertEquals(entries, repository.colonies(directory!!))

        rawConnection(file).use { connection ->
            connection.createStatement().use { sql ->
                sql.executeQuery("SELECT schema_version, (SELECT COUNT(*) FROM trade_neighbor_inventory) FROM world_metadata")
                    .use { rows ->
                        assertTrue(rows.next())
                        assertEquals(schema, rows.getInt(1))
                        assertEquals(if (schema == 24) 0 else 1, rows.getInt(2))
                    }
                sql.execute("DROP TRIGGER reject_save")
            }
        }
        repository.save(file, changed)
        assertEquals(changed, repository.load(file))
        rawConnection(file).use { connection ->
            connection.createStatement().use { sql ->
                sql.executeQuery("SELECT schema_version, wood, rations, junco_wood, junco_rations FROM world_metadata JOIN trade_neighbor_inventory " +
                    "ON singleton = world_id").use { row ->
                    assertTrue(row.next())
                    assertEquals(36, row.getInt("schema_version"))
                    assertEquals(16, row.getInt("wood"))
                    assertEquals(0, row.getInt("rations"))
                    assertEquals(12, row.getInt("junco_wood"))
                    assertEquals(0, row.getInt("junco_rations"))
                }
            }
        }
    }

    class RejectSave : Trigger {
        override fun fire(connection: Connection, before: Array<Any?>?, after: Array<Any?>?) {
            throw SQLException("Fallo simulado antes de confirmar la migración")
        }
    }

    @Test
    @Throws(Exception::class)
    fun incompatibleSchemasAreRejectedBeforeOverwritingTheSave() {
        val file = directory!!.resolve("version.mv.db")
        val initial = newColony("Anterior", 42).snapshot()
        repository.save(file, initial)
        assertEquals(file, repository.colonies(directory!!).single().file)
        val current = directory!!.resolve("vigente.mv.db")
        repository.save(current, initial)
        rawConnection(file).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate("UPDATE world_metadata SET schema_version = 23")
            }
        }
        assertEquals(current, repository.colonies(directory!!).single().file)
        assertThrows<SaveException>(SaveException::class.java, Executable { repository.load(file) })
        assertThrows<SaveException>(
            SaveException::class.java,
            Executable {
                repository.save(
                    file,
                    create("No debe reemplazar", 3, 3, 99).snapshot(),
                )
            },
        )

        rawConnection(file).use { connection ->
            connection.createStatement().use { statement ->
                statement
                    .executeQuery(
                        "SELECT schema_version, world_name, (SELECT COUNT(*) FROM map_cells) AS cells FROM world_metadata"
                    )
                    .use { row ->
                        assertTrue(row.next())
                        assertEquals(23, row.getInt("schema_version"))
                        assertEquals("Anterior", row.getString("world_name"))
                        assertEquals(initial.map.width * initial.map.height, row.getInt("cells"))
                    }
            }
        }
    }

    @Test
    fun loadingAMissingSaveDoesNotCreateAnEmptyDatabase() {
        val file = directory!!.resolve("no-existe.mv.db")
        assertThrows<SaveException>(SaveException::class.java, Executable { repository.load(file) })
        assertFalse(Files.exists(file))
    }

    @Test
    @Throws(Exception::class)
    fun incompleteMapsAreRejectedOnLoad() {
        val file = directory!!.resolve("incompleta.mv.db")
        repository.save(file, soilFixture())
        rawConnection(file).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate("DELETE FROM map_cells WHERE cell_index = 1")
            }
        }
        assertThrows<SaveException>(SaveException::class.java, Executable { repository.load(file) })
    }

    @Test
    @Throws(Exception::class)
    fun givenCabinWithoutDeliveredWood_whenLoadingWithWorkProgress_thenRejectsSave() {
        val file = directory!!.resolve("cabana-corrupta.mv.db")
        val world = newColony("Colonia", 42)
        world.colony().place(BuildingType.CABIN, Cell(28, 33), 0)
        repository.save(file, world.snapshot())
        rawConnection(file).use { connection ->
            connection.createStatement().use { statement ->
                assertEquals(
                    1,
                    statement.executeUpdate(
                        "UPDATE buildings SET progress = 1"
                    ),
                )
            }
        }
        assertThrows<SaveException>(SaveException::class.java, Executable { repository.load(file) })
    }

    @Test
    fun listingColoniesUsesSaveTimeAndPreservesSeparateFilesForEqualNames() {
        val first = directory!!.resolve("primera.mv.db")
        val second = directory!!.resolve("segunda.mv.db")
        val repository = H2SaveRepository()
        val initial = newColony("Bosque", 19).snapshot()
        repository.save(first, initial)
        rawConnection(first).use { db ->
            db.createStatement().use { sql ->
                sql.executeUpdate(
                    "UPDATE colony SET saved_at = TIMESTAMP WITH TIME ZONE '2020-03-05 06:07:08-03:00'"
                )
            }
        }
        repository.save(second, initial)
        val entries = repository.colonies(directory!!)
        assertEquals(listOf(second, first), entries.map(SavedColony::file))
        assertEquals(Instant.parse("2020-03-05T09:07:08Z"), entries.last().savedAt)
        repository.load(first)
        assertEquals(entries, repository.colonies(directory!!))
        repository.save(first, initial)
        val updated = repository.colonies(directory!!)
        assertEquals(listOf(first, second), updated.map(SavedColony::file))
        assertTrue(updated.first().savedAt.isAfter(entries.last().savedAt))
        assertEquals(entries.first(), updated.last())
    }

    companion object {
        private fun soilFixture(): WorldSnapshot {
            return WorldSnapshot(
                "Anterior",
                7,
                3,
                1,
                -54321,
                2,
                MapSnapshot(2, 2, listOf(Terrain.SOIL, Terrain.SOIL, Terrain.SOIL, Terrain.SOIL)),
                listOf(ScheduledCommand(20, 1, SetTerrain(1, 1, Terrain.GRASS))),
            )
        }

        @Throws(Exception::class)
        private fun rawConnection(file: Path): Connection {
            val path = file.toAbsolutePath().toString()
            return DriverManager.getConnection(
                "jdbc:h2:file:" + path.substring(0, path.length - ".mv.db".length),
                "sa",
                "",
            )
        }
    }
}
