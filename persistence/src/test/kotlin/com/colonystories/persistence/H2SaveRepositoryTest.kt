package com.colonystories.persistence

import com.colonystories.economy.internal.FoodPlot
import com.colonystories.economy.internal.Resource
import com.colonystories.economy.internal.Stockpile
import com.colonystories.persistence.H2SaveRepository.SavedColony
import com.colonystories.simulation.*
import com.colonystories.simulation.ColonySnapshot.*
import com.colonystories.simulation.WorldCommand.SetTerrain
import com.colonystories.simulation.WorldState.Companion.create
import com.colonystories.simulation.WorldState.Companion.newColony
import com.colonystories.simulation.WorldState.Companion.restore
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable
import org.junit.jupiter.api.io.TempDir

internal class H2SaveRepositoryTest {
    @TempDir var directory: Path? = null

    private val repository: SaveRepository = H2SaveRepository()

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
    @Throws(Exception::class)
    fun aFailureAfterDeletingTheOldRowsRollsBackTheWholeSave() {
        val file = directory!!.resolve("atomica.mv.db")
        val repository = H2SaveRepository()
        val world = newColony("Anterior", 42)
        val original = world.snapshot()
        repository.save(file, original)
        val entries = repository.colonies(directory!!)
        assertEquals(file, entries.single().file)
        rawConnection(file).use { connection ->
            connection.createStatement().use { statement ->
                // Fail after writing the replacement colony row and its timestamp.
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

    @Test
    @Throws(Exception::class)
    fun incompatibleSchemasAreRejectedBeforeOverwritingTheSave() {
        val file = directory!!.resolve("version.mv.db")
        repository.save(file, soilFixture())
        rawConnection(file).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate("UPDATE world_metadata SET schema_version = 999")
            }
        }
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
                        assertEquals(999, row.getInt("schema_version"))
                        assertEquals("Anterior", row.getString("world_name"))
                        assertEquals(4, row.getInt("cells"))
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
                        "UPDATE buildings SET progress = 1 WHERE delivered = 0"
                    ),
                )
            }
        }
        assertThrows<SaveException>(SaveException::class.java, Executable { repository.load(file) })
    }

    @Test
    @Throws(Exception::class)
    fun readsTheOriginalSchemaAndUpgradesItOnTheNextSave() {
        val file = directory!!.resolve("antigua.mv.db")
        val old: WorldSnapshot = soilFixture()
        repository.save(file, old)
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("DROP TABLE colony_chronicle, last_conversation, colonist_relationships")
                sql.execute("DROP TABLE hen_navigation_cells, hen_navigation, hens, forage_consumption")
                sql.execute("DROP TABLE navigation_cells, colonist_navigation")
                sql.execute("DROP TABLE hunger_memories, ration_shares_received, ration_decisions")
                sql.execute("DROP TABLE food_memories, mind_decisions, colonist_minds")
                sql.execute("DROP TABLE profession_experience, profession_slots")
                sql.execute("DROP TABLE trade_ballots, trade_votes, trade_reactions")
                sql.execute(
                    "DROP TABLE paused_jobs, food_plots, colony_tiles, colonists, buildings"
                )
                sql.execute("DROP TABLE colony_rocks, pending_returns")
                sql.execute("DROP TABLE trade_pact, colony")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 1")
            }
        }
        assertEquals(old, repository.load(file))
        val resumed = restore(repository.load(file))
        resumed.advanceTicks(20)
        repository.save(file, resumed.snapshot())
        assertEquals(resumed.snapshot(), repository.load(file))
    }

    @Test
    @Throws(Exception::class)
    fun listsAndUpgradesAColonyFromBeforeHungerWithoutReplacingItsWood() {
        val file = directory!!.resolve("colonia-v2.mv.db")
        val saves = H2SaveRepository()
        val before = newColony("Bosque antiguo", 42).snapshot()
        saves.save(file, before)
        val stockpile = Cell(32, 32)
        val stockpileIndex = stockpile.y * before.map.width + stockpile.x
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("DROP TABLE paused_jobs, food_plots")
                sql.execute(
                    "ALTER TABLE colony_tiles DROP COLUMN bush_marked, bush_units, stack_kind, stack_units, stock_filter"
                )
                sql.execute(
                    "ALTER TABLE colonists DROP COLUMN cargo_kind, job_kind, hunger, health"
                )
                sql.execute("ALTER TABLE buildings DROP COLUMN owner_id")
                sql.executeUpdate(
                    "UPDATE colony_tiles SET wood = 7, stockpile = TRUE WHERE cell = " +
                        stockpileIndex
                )
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 2")
            }
        }
        assertEquals(file, saves.colonies(directory!!).first().file)
        val migrated = saves.load(file)
        assertEquals(7, migrated.colony!!.unitsAt(stockpile, Resource.WOOD))
        assertEquals(Stockpile.WOOD, migrated.colony!!.stockpiles.get(stockpile))
        assertEquals(
            2,
            migrated.colony!!
                .piles
                .values
                .filter { pile -> pile.resource == Resource.FOOD }
                .sumOf { pile -> pile.units },
        )
        assertFalse(migrated.colony!!.bushes.isEmpty())
        assertEquals(before.colony!!.colonists, migrated.colony!!.colonists)

        saves.save(file, migrated)

        assertEquals(migrated, saves.load(file))
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.executeQuery("SELECT schema_version FROM world_metadata").use { rows ->
                    assertTrue(rows.next())
                    assertEquals(21, rows.getInt(1))
                }
            }
        }
    }

    @Test
    @Throws(Exception::class)
    fun upgradesOldAssignmentsAndKeepsProfessionSlotsAndExperienceAcrossReloads() {
        val file = directory!!.resolve("oficios.mv.db")
        val old = newColony("Oficios", 42)
        old.colony().assign(1, ColonySnapshot.Role.GATHER)
        repository.save(file, old.snapshot())
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("DROP TABLE profession_experience, profession_slots")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 4")
            }
        }
        val world = restore(repository.load(file))
        assertEquals(old.snapshot(), world.snapshot())
        assertTrue(world.colony().setProfessionSlots(ColonySnapshot.Role.LUMBER, 2))
        assertTrue(world.colony().markTree(Cell(26, 32), true))
        assertTrue(world.colony().markTree(Cell(26, 34), true))
        world.advanceTicks(60)
        val trained = world.snapshot()
        assertEquals(ColonySnapshot.Role.GATHER, trained.colony!!.colonists.first().role)
        assertEquals(2, trained.colony!!.slots(ColonySnapshot.Role.LUMBER))
        assertEquals(1, trained.colony!!.occupiedSlots(ColonySnapshot.Role.LUMBER))
        assertTrue(trained.colony!!.colonists.last().experienceIn(ColonySnapshot.Role.LUMBER) > 0)

        repository.save(file, trained)
        val reloaded = restore(repository.load(file))
        assertEquals(trained, reloaded.snapshot())
        reloaded.advanceTicks(120)
        world.advanceTicks(120)
        assertEquals(world.snapshot(), reloaded.snapshot())
    }

    @Test
    @Throws(Exception::class)
    fun versionFiveKeepsInProgressWorkAndStartsWithSeededBoldness() {
        val file = directory!!.resolve("intenciones-anteriores.mv.db")
        val original = newColony("Tala pendiente", 42)
        val initial = original.snapshot().colony!!.colonists.first()
        val tree = Cell(26, 32)
        assertTrue(original.colony().markTree(tree, true))
        original.advanceTicks(1)
        val working = original.snapshot().colony!!.colonists.first()
        assertEquals(ColonySnapshot.Action.CHOP, working.job.action)

        repository.save(file, original.snapshot())
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("ALTER TABLE colonists DROP COLUMN boldness_adjustment, choice_reason")
                sql.execute("ALTER TABLE paused_jobs DROP COLUMN choice_reason")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 5")
            }
        }
        val loaded = restore(repository.load(file))
        val recovered = loaded.snapshot().colony!!.colonists.first()
        assertEquals(initial.boldness(42), recovered.boldness(42))
        assertEquals(0, recovered.boldnessAdjustment)
        assertEquals(working.position, recovered.position)
        assertEquals(working.job.action, recovered.job.action)
        assertEquals(working.job.source, recovered.job.source)
        assertEquals(working.job.destination, recovered.job.destination)
        assertEquals(JobReason.ONGOING_WORK, recovered.job.reason)

        loaded.advanceTicks(60)
        assertFalse(loaded.snapshot().colony!!.trees.containsKey(tree))
        repository.save(file, loaded.snapshot())
        assertEquals(loaded.snapshot(), repository.load(file))
    }

    @Test
    @Throws(Exception::class)
    fun versionSixStartsWithZeroFatigueAndKeepsWorkInProgress() {
        val file = directory!!.resolve("antes-del-descanso.mv.db")
        val original = newColony("Tala pendiente", 42)
        val tree = Cell(26, 32)
        assertTrue(original.colony().markTree(tree, true))
        original.advanceTicks(1)
        val working = original.snapshot().colony!!.colonists.first()
        assertEquals(ColonySnapshot.Action.CHOP, working.job.action)
        assertEquals(1, working.fatigue)
        repository.save(file, original.snapshot())
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("ALTER TABLE colonists DROP COLUMN fatigue")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 6")
            }
        }
        val loaded = restore(repository.load(file))

        assertTrue(
            loaded
                .snapshot()
                .colony!!
                .colonists
                .all { person -> person.fatigue == 0 }
        )
        assertEquals(working.job, loaded.snapshot().colony!!.colonists.first().job)
        loaded.advanceTicks(60)
        assertFalse(loaded.snapshot().colony!!.trees.containsKey(tree))
        repository.save(file, loaded.snapshot())
        assertEquals(loaded.snapshot(), repository.load(file))
    }

    @Test
    @Throws(Exception::class)
    fun versionSevenLoadsWithoutScarcityTablesAndUsesSeededPredisposition() {
        val file = directory!!.resolve("antes-de-la-escasez.mv.db")
        val original = newColony("Claro", 5)
        original.advanceTicks(24)
        repository.save(file, original.snapshot())
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("DROP TABLE hunger_memories, ration_shares_received, ration_decisions")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 7")
            }
        }
        val loaded = repository.load(file)

        val people = loaded.colony!!.colonists
        assertTrue(
            people.all { person -> person.scarcity.equals(ScarcityMemory.EMPTY) }
        )
        assertTrue(people.all { person -> person.mind.equals(MindState.EMPTY) })
        assertEquals(original.snapshot().colony!!.piles, loaded.colony!!.piles)
        assertEquals(original.snapshot().tick, loaded.tick)
        assertEquals(2, people.first().sharingPredisposition(loaded.generationSeed))
        assertEquals(1, people.last().sharingPredisposition(loaded.generationSeed))
        repository.save(file, loaded)
        assertEquals(loaded, repository.load(file))
    }

    @Test
    @Throws(Exception::class)
    fun versionEightKeepsScarcityHistoryAndStartsGenerosityFromTheSeed() {
        val file = directory!!.resolve("antes-de-la-entrega.mv.db")
        val initial = newColony("Claro con recuerdos", 5).snapshot()
        val decision =
            RationDecision(
                6,
                2,
                Cell(32, 32),
                RationDecision.Status.SHARED,
                2,
                3,
                0,
                0,
                true,
                1,
                false,
            )
        val giverMemory = ScarcityMemory(mutableListOf<Long>(3L), emptyMap(), decision, 1)
        val receiverMemory =
            ScarcityMemory(mutableListOf<Long>(), mapOf(1L to 1), null, -1)
        val alba =
            Colonist(
                1,
                "Alba",
                Cell(31, 32),
                ColonySnapshot.Role.FREE,
                null,
                0,
                Job.IDLE,
                67,
                100,
                Job.IDLE,
                emptyMap(),
                0,
                0,
                giverMemory,
            )
        val bruno =
            Colonist(
                2,
                "Bruno",
                Cell(33, 32),
                ColonySnapshot.Role.FREE,
                null,
                0,
                Job.IDLE,
                31,
                100,
                Job.IDLE,
                emptyMap(),
                0,
                0,
                receiverMemory,
            )
        val original = initial.colony!!
        val colony =
            ColonySnapshot(
                original.trees,
                original.bushes,
                original.piles,
                original.stockpiles,
                original.buildings,
                listOf(alba, bruno),
                original.foodPlots,
                original.professionSlots,
            )
        val snapshot =
            WorldSnapshot(
                initial.name,
                24,
                initial.nextEntityId,
                initial.generationSeed,
                initial.randomState,
                initial.nextCommandSequence,
                initial.map,
                initial.pendingCommands,
                colony,
            )
        repository.save(file, snapshot)
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("ALTER TABLE colonists DROP COLUMN generosity_adjustment")
                sql.execute("ALTER TABLE ration_decisions DROP COLUMN generosity")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 8")
            }
        }
        val loaded = repository.load(file)
        val people = loaded.colony!!.colonists
        assertEquals(2, people.first().generosity(loaded.generationSeed))
        assertEquals(1, people.last().generosity(loaded.generationSeed))
        val loadedGiver = people.first().scarcity
        assertEquals(listOf(3L), loadedGiver.maximumHungerTicks)
        assertEquals(RationDecision.Status.SHARED, loadedGiver.lastDecision!!.status)
        assertEquals(2, loadedGiver.lastDecision!!.generosity)
        assertEquals(mapOf(1L to 1), people.last().scarcity.sharesReceived)

        repository.save(file, loaded)
        assertEquals(loaded, repository.load(file))
    }

    @Test
    @Throws(Exception::class)
    fun readsVersionThreeWithoutFarmTablesAndContinuesAFarmAfterSaving() {
        val file = directory!!.resolve("quinta.mv.db")
        val old = newColony("Quinta", 42).snapshot()
        repository.save(file, old)
        rawConnection(file).use { db ->
            db.createStatement().use { sql ->
                sql.execute("DROP TABLE food_plots")
                sql.executeUpdate("UPDATE world_metadata SET schema_version = 3")
            }
        }
        assertEquals(file, H2SaveRepository().colonies(directory!!).first().file)
        assertEquals(old, repository.load(file))

        val original = restore(repository.load(file))
        val lettuce = Cell(30, 30)
        val orchard = Cell(30, 31)
        val stock = Cell(34, 31)
        assertTrue(original.colony().plant(lettuce, FoodPlot.Kind.VEGETABLE))
        assertTrue(original.colony().plant(orchard, FoodPlot.Kind.ORCHARD))
        assertTrue(original.colony().addStockpile(stock, Stockpile.FOOD))
        var harvesting = original.snapshot()
        var i = 0
        while (
            i < 2500 &&
                !harvesting.colony!!
                    .colonists
                    .any { person ->
                        person.job.action == ColonySnapshot.Action.HARVEST &&
                            person.job.destination == lettuce
                    }
        ) {
            original.advanceTicks(1)
            harvesting = original.snapshot()
            i++
        }
        assertTrue(
            harvesting.colony!!
                .colonists
                .any { person ->
                    person.job.action == ColonySnapshot.Action.HARVEST &&
                        lettuce == person.job.destination
                }
        )
        assertTrue(harvesting.colony!!.foodPlots.getValue(lettuce).units > 0)
        repository.save(file, harvesting)
        val restored = repository.load(file)
        assertEquals(harvesting, restored)
        assertEquals(harvesting.calendar(), restored.calendar())

        val resumed = restore(restored)
        original.advanceTicks(450)
        resumed.advanceTicks(450)
        assertEquals(original.snapshot(), resumed.snapshot())
        assertTrue(resumed.snapshot().colony!!.unitsAt(stock, Resource.FOOD) > 0)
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
