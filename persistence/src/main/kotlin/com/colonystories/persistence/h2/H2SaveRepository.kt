package com.colonystories.persistence.h2

import com.colonystories.persistence.h2.colony.ColonyTables
import com.colonystories.persistence.h2.content.CatalogTables
import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.persistence.h2.world.WorldTables
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.usecases.saves.SaveException
import com.colonystories.usecases.saves.SaveRepository
import com.colonystories.usecases.saves.SaveRepository.EditSession
import com.colonystories.usecases.saves.SaveRepository.SavedColony
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.OffsetDateTime
import java.util.List.copyOf as immutableList
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Confirma cambios de la partida en H2 y reconstruye su estado para continuar. */
class H2SaveRepository : SaveRepository {
    override fun newFile(directory: Path): Path = directory.resolve("${UUID.randomUUID()}$FILE_SUFFIX")

    override fun exists(file: Path): Boolean = Files.exists(file)

    override fun openForEditing(file: Path): EditSession {
        val requested = validatePath(file)
        try {
            val parent = requested.parent
            if (!Files.isDirectory(parent)) Files.createDirectories(parent)
            val candidate = validatePath(parent.toRealPath().resolve(requested.fileName))
            val target = if (Files.notExists(candidate, NOFOLLOW_LINKS)) candidate else realSavePath(candidate)
            // Reserve the path before opening a channel. Closing a second channel can release the first lock.
            if (!activeEdits.add(target)) throw SaveException(OPEN_IN_ANOTHER_INSTANCE)
            try {
                val lockFile = target.resolveSibling(target.fileName.toString().removeSuffix(FILE_SUFFIX) + ".lock")
                val channel = FileChannel.open(lockFile, CREATE, WRITE, NOFOLLOW_LINKS)
                try {
                    val lock = channel.tryLock() ?: throw SaveException(OPEN_IN_ANOTHER_INSTANCE)
                    return H2EditSession(target, lock)
                } catch (failure: Throwable) {
                    channel.use { throw failure }
                }
            } catch (failure: Throwable) {
                activeEdits.remove(target)
                throw failure
            }
        } catch (failure: OverlappingFileLockException) {
            throw SaveException(OPEN_IN_ANOTHER_INSTANCE, failure)
        } catch (failure: IOException) {
            throw SaveException("No se pudo abrir la partida para editar: $requested", failure)
        }
    }

    private inner class H2EditSession(override val file: Path, private val lock: FileLock) : EditSession {
        @Synchronized
        override fun load(): WorldSnapshot {
            check(lock.isValid) { "La sesión de edición está cerrada" }
            return loadConfirmed(file)
        }

        @Synchronized
        override fun save(snapshot: WorldSnapshot) {
            check(lock.isValid) { "La sesión de edición está cerrada" }
            saveConfirmed(file, snapshot)
        }

        @Synchronized
        override fun close() {
            val channel = lock.channel()
            if (!channel.isOpen) return
            try {
                channel.close()
            } catch (failure: IOException) {
                throw SaveException("No se pudo cerrar la sesión de edición: $file", failure)
            } finally {
                activeEdits.remove(file)
            }
        }
    }

    private fun saveConfirmed(target: Path, snapshot: WorldSnapshot) {
        snapshot.colony?.validate(snapshot.map, snapshot.nextEntityId, snapshot.tick, snapshot.catalog)
        try {
            open(target, false).use { connection ->
                val schema = committedSchema(connection)
                val existingSave = schema != null
                if (!existingSave) {
                    WorldTables.create(connection)
                    CatalogTables.create(connection)
                    ColonyTables.create(connection)
                } else if (schema < SCHEMA_VERSION) {
                    // H2 commits DDL separately. The version and all save data still commit together below.
                    ColonyTables.upgradeSchema(connection)
                }
                connection.autoCommit = false
                try {
                    if (schema != null && readCatalog(connection, schema) != snapshot.catalog) {
                        throw SaveException("El catálogo de la instantánea difiere del catálogo de la partida")
                    }
                    if (!existingSave) {
                        CatalogTables.clear(connection)
                        CatalogTables.write(connection, snapshot.catalog)
                    }
                    if (schema != null && schema < POPULATION_SCHEMA_VERSION) CatalogTables.addPopulationDefinitions(connection)
                    if (schema != null && schema < REPAIR_SCHEMA_VERSION) CatalogTables.addRepairDefinitions(connection)
                    if (schema != null && schema < 36) CatalogTables.addCemetery(connection)
                    if (schema != null && schema < ROAD_SCHEMA_VERSION) CatalogTables.addDirtFloor(connection)
                    val changes = RowChanges()
                    WorldTables.collect(changes, snapshot, SCHEMA_VERSION, CatalogTables.CONTENT_VERSION)
                    ColonyTables.collect(changes, snapshot.colony, snapshot.map.width)
                    changes.apply(connection, existingSave)
                    if (snapshot.colony != null) {
                        connection.createStatement().use { sql ->
                            sql.executeUpdate("UPDATE colony SET saved_at = CURRENT_TIMESTAMP WHERE world_id = 1")
                        }
                    }
                    connection.commit()
                } catch (failure: Exception) {
                    try {
                        connection.rollback()
                    } catch (rollbackFailure: SQLException) {
                        failure.addSuppressed(rollbackFailure)
                    }
                    throw failure
                }
            }
        } catch (failure: SQLException) {
            throw SaveException("No se pudo guardar la partida: $target", failure)
        } catch (failure: IOException) {
            throw SaveException("No se pudo guardar la partida: $target", failure)
        }
    }

    override fun load(file: Path): WorldSnapshot {
        val requested = validatePath(file)
        if (!Files.isRegularFile(requested)) {
            throw SaveException("La partida no existe: $requested")
        }
        try {
            return loadConfirmed(realSavePath(requested))
        } catch (failure: IOException) {
            throw SaveException("La partida no se pudo cargar: $requested", failure)
        }
    }

    private fun loadConfirmed(target: Path): WorldSnapshot {
        if (!Files.isRegularFile(target)) {
            throw SaveException("La partida no existe: $target")
        }
        try {
            open(target, true).use { connection ->
                connection.transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ
                connection.autoCommit = false
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery("SELECT * FROM world_metadata WHERE singleton = 1")
                        .use { row ->
                            if (!row.next()) {
                                throw SaveException("El archivo no contiene una partida confirmada")
                            }
                            val schema = row.getInt("schema_version")
                            val content = row.getInt("content_version")
                            verifyVersions(schema, content)
                            val catalog = readCatalog(connection, schema)
                            val width = row.getInt("map_width")
                            val height = row.getInt("map_height")
                            val tick = row.getLong("world_tick")
                            val map = WorldTables.readMap(connection, width, height)
                            val snapshot =
                                WorldSnapshot(
                                    row.getString("world_name"),
                                    tick,
                                    row.getLong("next_entity_id"),
                                    row.getLong("generation_seed"),
                                    row.getLong("random_state"),
                                    row.getLong("next_command_sequence"),
                                    map,
                                    WorldTables.readCommands(connection),
                                    ColonyTables.read(
                                        connection, width, height, catalog, tick,
                                        hasValleyInventory = schema >= VALLEY_INVENTORY_SCHEMA_VERSION,
                                        hasPartners = schema >= TRADE_PARTNERS_SCHEMA_VERSION,
                                        hasEmbargoDeadline = schema >= EMBARGO_DEADLINE_SCHEMA_VERSION,
                                        hasTradeConflict = schema >= TRADE_CONFLICT_SCHEMA_VERSION,
                                        hasTradeRoutes = schema >= TRADE_ROUTES_SCHEMA_VERSION,
                                        hasLoadingCrew = schema >= TRADE_CREW_SCHEMA_VERSION,
                                        hasTradePrecedents = schema >= TRADE_PRECEDENTS_SCHEMA_VERSION,
                                        hasPopulation = schema >= POPULATION_SCHEMA_VERSION,
                                        hasRepairWorkshops = schema >= REPAIR_SCHEMA_VERSION,
                                        hasSchoolStaff = schema >= SCHOOL_STAFF_SCHEMA_VERSION,
                                        hasLifeHistory = schema >= 36,
                                        hasRaidProximityDamage = schema >= RAID_DAMAGE_SCHEMA_VERSION,
                                        hasRoads = schema >= ROAD_SCHEMA_VERSION,
                                        hasFasterStoneRoads = schema >= STONE_ROAD_SCHEMA_VERSION,
                                    ),
                                    catalog,
                                    identifyStacks = false,
                                )
                            snapshot.colony?.validate(snapshot.map, snapshot.nextEntityId, snapshot.tick, catalog)
                            connection.commit()
                            return snapshot
                        }
                }
            }
        } catch (failure: SQLException) {
            throw SaveException("La partida no se pudo cargar o es inconsistente: $target", failure)
        } catch (failure: IllegalArgumentException) {
            throw SaveException("La partida no se pudo cargar o es inconsistente: $target", failure)
        } catch (failure: ArithmeticException) {
            throw SaveException("La partida no se pudo cargar o es inconsistente: $target", failure)
        }
    }

    /** The in-file timestamp is unaffected by visiting the recovery screen. */
    override fun colonies(directory: Path): List<SavedColony> {
        if (!Files.isDirectory(directory)) return emptyList()
        val result = mutableListOf<SavedColony>()
        try {
            Files.newDirectoryStream(directory, "*$FILE_SUFFIX").use { files ->
                for (file in files) {
                    if (!Files.isRegularFile(file)) continue
                    try {
                        open(realSavePath(file), true).use { db ->
                            db.prepareStatement(
                                    """
                                    SELECT world_name, saved_at FROM world_metadata JOIN colony ON singleton = world_id
                                    WHERE schema_version BETWEEN ? AND ? AND content_version = ?
                                    """.trimIndent()
                                )
                                .use { sql ->
                                    sql.setInt(1, OLDEST_SCHEMA_VERSION)
                                    sql.setInt(2, SCHEMA_VERSION)
                                    sql.setInt(3, CatalogTables.CONTENT_VERSION)
                                    sql.executeQuery().use { row ->
                                        if (row.next())
                                            result.add(
                                                SavedColony(
                                                    file,
                                                    row.getString(1),
                                                    row.getObject(2, OffsetDateTime::class.java)
                                                        .toInstant(),
                                                )
                                            )
                                    }
                                }
                        }
                    } catch (_: SQLException) {
                        // Skip unreadable files and keep listing the other colonies.
                    } catch (_: IOException) {
                        // A save may have moved while listing the directory.
                    } catch (_: IllegalArgumentException) {}
                }
            }
        } catch (failure: IOException) {
            throw SaveException("No se pudo leer la carpeta de partidas", failure)
        }
        result.sortWith(compareByDescending(SavedColony::savedAt).thenBy { it.file.toString() })
        return immutableList(result)
    }

    companion object {
        private const val EMBARGO_DEADLINE_SCHEMA_VERSION = 27
        private const val TRADE_CONFLICT_SCHEMA_VERSION = 28
        private const val TRADE_ROUTES_SCHEMA_VERSION = 29
        private const val TRADE_CREW_SCHEMA_VERSION = 30
        private const val TRADE_PRECEDENTS_SCHEMA_VERSION = 31
        private const val POPULATION_SCHEMA_VERSION = 32
        private const val REPAIR_SCHEMA_VERSION = 33
        private const val SCHOOL_STAFF_SCHEMA_VERSION = 34
        private const val RAID_DAMAGE_SCHEMA_VERSION = 35
        private const val ROAD_SCHEMA_VERSION = 37
        private const val STONE_ROAD_SCHEMA_VERSION = 38
        private const val SCHEMA_VERSION = STONE_ROAD_SCHEMA_VERSION
        private const val TRADE_PARTNERS_SCHEMA_VERSION = 26
        private const val VALLEY_INVENTORY_SCHEMA_VERSION = 25
        private const val OLDEST_SCHEMA_VERSION = 24
        private const val FILE_SUFFIX = ".mv.db"
        private const val OPEN_IN_ANOTHER_INSTANCE = "Esta partida está abierta en otra instancia. Cerrala y volvé a intentar"
        private val activeEdits = ConcurrentHashMap.newKeySet<Path>()

        @Throws(SQLException::class)
        private fun open(file: Path, mustExist: Boolean): Connection {
            val path = file.toString()
            val base = path.substring(0, path.length - FILE_SUFFIX.length)
            val options = if (mustExist) ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r" else ";WRITE_DELAY=0"
            return DriverManager.getConnection("jdbc:h2:file:" + base + options, "sa", "")
        }

        private fun validatePath(file: Path): Path {
            val target = file.toAbsolutePath()
            require(
                !(target.getFileName() == null ||
                    !target.getFileName().toString().endsWith(FILE_SUFFIX) ||
                    target.getFileName().toString().length <= FILE_SUFFIX.length ||
                    target.toString().contains(";"))
            ) {
                "Usar un archivo .mv.db sin ';' en su ruta"
            }
            return target
        }

        private fun realSavePath(file: Path): Path = validatePath(file.toRealPath())

        private fun readCatalog(connection: Connection, schema: Int) = CatalogTables.read(
            connection,
            allowLegacyDefinitions = schema < POPULATION_SCHEMA_VERSION,
            allowLegacyRepairs = schema < REPAIR_SCHEMA_VERSION,
            allowLegacyCemetery = schema < 36,
            allowLegacyFloors = schema < ROAD_SCHEMA_VERSION,
        )

        @Throws(SQLException::class)
        private fun committedSchema(connection: Connection): Int? {
            connection.metaData.getTables(null, "PUBLIC", "WORLD_METADATA", null).use { tables ->
                if (!tables.next()) return null
            }
            connection.createStatement().use { statement ->
                statement
                    .executeQuery(
                        "SELECT schema_version, content_version FROM world_metadata WHERE singleton = 1"
                    )
                    .use { row ->
                        if (!row.next()) return null
                        val schema = row.getInt(1)
                        verifyVersions(schema, row.getInt(2))
                        return schema
                    }
            }
        }

        private fun verifyVersions(schema: Int, content: Int) {
            val expectedContent = CatalogTables.CONTENT_VERSION
            if (schema !in OLDEST_SCHEMA_VERSION..SCHEMA_VERSION || content != expectedContent) {
                throw SaveException(
                    "Versión incompatible de partida: esquema $schema, contenido $content. " +
                        "Se esperaba esquema entre $OLDEST_SCHEMA_VERSION y $SCHEMA_VERSION y contenido $expectedContent."
                )
            }
        }
    }
}
