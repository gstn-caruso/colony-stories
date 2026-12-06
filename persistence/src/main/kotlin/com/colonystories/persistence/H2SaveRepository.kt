package com.colonystories.persistence

import com.colonystories.simulation.Cell
import com.colonystories.simulation.GroundWear
import com.colonystories.simulation.MapSnapshot
import com.colonystories.simulation.ScheduledCommand
import com.colonystories.simulation.Terrain
import com.colonystories.simulation.WorldCommand.SetTerrain
import com.colonystories.simulation.WorldSnapshot
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.List.copyOf as immutableList

/** Adaptador JDBC sin servidor, ORM ni conexiones compartidas con el mundo activo. */
class H2SaveRepository : SaveRepository {
    override fun save(file: Path, snapshot: WorldSnapshot) {
        snapshot.colony?.validate(snapshot.map, snapshot.nextEntityId, snapshot.tick)
        val target = validatePath(file)
        try {
            Files.createDirectories(target.parent)
            open(target, false).use { connection ->
                verifyExistingVersion(connection)
                // H2 confirma DDL implícitamente: el esquema se prepara antes de la transacción de
                // datos.
                createSchema(connection)
                connection.autoCommit = false
                try {
                    connection.createStatement().use { statement ->
                        statement.executeUpdate("DELETE FROM world_metadata")
                    }
                    writeMetadata(connection, snapshot)
                    writeMap(connection, snapshot.map)
                    writeCommands(connection, snapshot.pendingCommands)
                    ColonyTables.write(connection, snapshot.colony, snapshot.map.width)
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
        val target = validatePath(file)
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
                            verifyVersions(schema, row.getInt("content_version"))
                            val width = row.getInt("map_width")
                            val height = row.getInt("map_height")
                            val map = readMap(connection, width, height, schema)
                            val restartTrailSearches = schema == 18 &&
                                map.groundWear.values.any { it.wear >= 4 && it.intensity == 0 }
                            var snapshot =
                                WorldSnapshot(
                                    row.getString("world_name"),
                                    row.getLong("world_tick"),
                                    row.getLong("next_entity_id"),
                                    row.getLong("generation_seed"),
                                    row.getLong("random_state"),
                                    row.getLong("next_command_sequence"),
                                    map,
                                    readCommands(connection),
                                    if (schema == 1) null
                                    else
                                        ColonyTables.read(
                                            connection,
                                            width,
                                            height,
                                            schema,
                                            restartTrailSearches,
                                        ),
                                )
                            if (schema < 17) snapshot = snapshot.withLegacyHens()
                            snapshot.colony?.validate(
                                snapshot.map,
                                snapshot.nextEntityId,
                                snapshot.tick,
                            )
                            if (schema == 2) snapshot = snapshot.withLegacyFoodSupplies()
                            if (schema < 11) snapshot = snapshot.withStartingRocks()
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

    data class SavedColony(val file: Path, val name: String, val savedAt: Instant)

    /** The in-file timestamp is unaffected by visiting the recovery screen. */
    fun colonies(directory: Path): List<SavedColony> {
        if (!Files.isDirectory(directory)) return emptyList()
        val result = mutableListOf<SavedColony>()
        try {
            Files.newDirectoryStream(directory, "*$FILE_SUFFIX").use { files ->
                for (file in files) {
                    if (!Files.isRegularFile(file)) continue
                    try {
                        open(validatePath(file), true).use { db ->
                            db.prepareStatement(
                                    """
                                    SELECT world_name, saved_at FROM world_metadata JOIN colony ON singleton = world_id
                                    WHERE schema_version BETWEEN 2 AND ? AND content_version = ?

                                    """
                                        .trimIndent()
                                )
                                .use { sql ->
                                    sql.setInt(1, SCHEMA_VERSION)
                                    sql.setInt(2, CONTENT_VERSION)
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
                        // An old technical scenario or an unreadable file must not hide the other
                        // colonies.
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
        private const val SCHEMA_VERSION = 21
        private const val CONTENT_VERSION = 1
        private const val FILE_SUFFIX = ".mv.db"

        @Throws(SQLException::class)
        private fun open(file: Path, mustExist: Boolean): Connection {
            val path = file.toString()
            val base = path.substring(0, path.length - FILE_SUFFIX.length)
            val options = if (mustExist) ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r" else ";WRITE_DELAY=0"
            return DriverManager.getConnection("jdbc:h2:file:" + base + options, "sa", "")
        }

        private fun validatePath(file: Path): Path {
            val target = file.toAbsolutePath().normalize()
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

        @Throws(SQLException::class)
        private fun verifyExistingVersion(connection: Connection) {
            connection.getMetaData().getTables(null, "PUBLIC", "WORLD_METADATA", null).use { tables
                ->
                if (!tables.next()) {
                    return
                }
            }
            connection.createStatement().use { statement ->
                statement
                    .executeQuery(
                        "SELECT schema_version, content_version FROM world_metadata WHERE singleton = 1"
                    )
                    .use { row ->
                        if (row.next()) {
                            verifyVersions(row.getInt(1), row.getInt(2))
                        }
                    }
            }
        }

        private fun verifyVersions(schema: Int, content: Int) {
            if (schema < 1 || schema > SCHEMA_VERSION || content != CONTENT_VERSION) {
                throw SaveException(
                    ("Versión incompatible de partida: esquema " +
                        schema +
                        ", contenido " +
                        content +
                        "; esperados " +
                        SCHEMA_VERSION +
                        "/" +
                        CONTENT_VERSION)
                )
            }
        }

        @Throws(SQLException::class)
        private fun createSchema(connection: Connection) {
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS world_metadata (
                        singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
                        schema_version INTEGER NOT NULL,
                        content_version INTEGER NOT NULL,
                        world_name VARCHAR NOT NULL,
                        world_tick BIGINT NOT NULL CHECK (world_tick >= 0),
                        next_entity_id BIGINT NOT NULL CHECK (next_entity_id > 0),
                        generation_seed BIGINT NOT NULL,
                        random_state BIGINT NOT NULL,
                        next_command_sequence BIGINT NOT NULL CHECK (next_command_sequence > 0),
                        map_width INTEGER NOT NULL CHECK (map_width > 0),
                        map_height INTEGER NOT NULL CHECK (map_height > 0)
                    )

                    """
                        .trimIndent()
                )
                ColonyTables.create(statement)
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS map_cells (
                        cell_index INTEGER PRIMARY KEY CHECK (cell_index >= 0),
                        world_id INTEGER NOT NULL CHECK (world_id = 1)
                            REFERENCES world_metadata(singleton) ON DELETE CASCADE,
                        terrain_type VARCHAR(16) NOT NULL
                            CHECK (terrain_type IN ('SOIL', 'GRASS', 'SAND', 'STONE', 'WATER'))
                    )

                    """
                        .trimIndent()
                )
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS ground_wear (
                        cell_index INTEGER PRIMARY KEY REFERENCES map_cells(cell_index) ON DELETE CASCADE,
                        wear INTEGER NOT NULL CHECK (wear BETWEEN 0 AND 24),
                        footsteps INTEGER NOT NULL CHECK (footsteps >= 0),
                        CHECK (wear > 0 OR footsteps > 0)
                    )

                    """
                        .trimIndent()
                )
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS pending_commands (
                        sequence_id BIGINT PRIMARY KEY CHECK (sequence_id > 0),
                        world_id INTEGER NOT NULL CHECK (world_id = 1)
                            REFERENCES world_metadata(singleton) ON DELETE CASCADE,
                        due_tick BIGINT NOT NULL CHECK (due_tick > 0),
                        command_type VARCHAR(32) NOT NULL CHECK (command_type = 'SET_TERRAIN'),
                        target_x INTEGER NOT NULL CHECK (target_x >= 0),
                        target_y INTEGER NOT NULL CHECK (target_y >= 0),
                        terrain_type VARCHAR(16) NOT NULL
                            CHECK (terrain_type IN ('SOIL', 'GRASS', 'SAND', 'STONE', 'WATER'))
                    )

                    """
                        .trimIndent()
                )
            }
        }

        @Throws(SQLException::class)
        private fun writeMetadata(connection: Connection, snapshot: WorldSnapshot) {
            connection
                .prepareStatement(
                    """
                    INSERT INTO world_metadata
                    (singleton, schema_version, content_version, world_name, world_tick, next_entity_id,
                     generation_seed, random_state, next_command_sequence, map_width, map_height)
                    VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

                    """
                        .trimIndent()
                )
                .use { statement ->
                    statement.setInt(1, SCHEMA_VERSION)
                    statement.setInt(2, CONTENT_VERSION)
                    statement.setString(3, snapshot.name)
                    statement.setLong(4, snapshot.tick)
                    statement.setLong(5, snapshot.nextEntityId)
                    statement.setLong(6, snapshot.generationSeed)
                    statement.setLong(7, snapshot.randomState)
                    statement.setLong(8, snapshot.nextCommandSequence)
                    statement.setInt(9, snapshot.map.width)
                    statement.setInt(10, snapshot.map.height)
                    statement.executeUpdate()
                }
        }

        @Throws(SQLException::class)
        private fun writeMap(connection: Connection, map: MapSnapshot) {
            connection
                .prepareStatement(
                    "INSERT INTO map_cells (cell_index, world_id, terrain_type) VALUES (?, 1, ?)"
                )
                .use { statement ->
                    for (i in 0..<map.terrain.size) {
                        statement.setInt(1, i)
                        statement.setString(2, map.terrain.get(i).name)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
            if (map.groundWear.isEmpty()) return
            connection.prepareStatement(
                "INSERT INTO ground_wear (cell_index, wear, footsteps) VALUES (?, ?, ?)"
            ).use { statement ->
                for ((cell, wear) in map.groundWear.toSortedMap()) {
                    statement.setInt(1, ColonyTables.index(cell, map.width))
                    statement.setInt(2, wear.wear)
                    statement.setInt(3, wear.footsteps)
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }

        @Throws(SQLException::class)
        private fun writeCommands(connection: Connection, commands: List<ScheduledCommand>) {
            connection
                .prepareStatement(
                    """
                    INSERT INTO pending_commands
                    (sequence_id, world_id, due_tick, command_type, target_x, target_y, terrain_type)
                    VALUES (?, 1, ?, 'SET_TERRAIN', ?, ?, ?)

                    """
                        .trimIndent()
                )
                .use { statement ->
                    for (scheduled in commands) {
                        when (val change = scheduled.command) {
                            is SetTerrain -> {
                                statement.setLong(1, scheduled.sequence)
                                statement.setLong(2, scheduled.tick)
                                statement.setInt(3, change.x)
                                statement.setInt(4, change.y)
                                statement.setString(5, change.terrain.name)
                            }
                        }
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
        }

        @Throws(SQLException::class)
        private fun readMap(connection: Connection, width: Int, height: Int, schema: Int): MapSnapshot {
            val cells: MutableList<Terrain> = ArrayList<Terrain>()
            val groundWear = mutableMapOf<Cell, GroundWear>()
            connection.createStatement().use { statement ->
                statement
                    .executeQuery(
                        "SELECT cell_index, terrain_type FROM map_cells ORDER BY cell_index"
                    )
                    .use { rows ->
                        while (rows.next()) {
                            if (rows.getInt(1) != cells.size) {
                                throw SaveException(
                                    "La grilla tiene casillas ausentes o índices inválidos"
                                )
                            }
                            cells.add(Terrain.valueOf(rows.getString(2)))
                        }
                    }
                if (schema >= 18) {
                    statement.executeQuery("SELECT cell_index, wear, footsteps FROM ground_wear").use { rows ->
                        while (rows.next()) {
                            val cell = ColonyTables.requiredCell(rows, "cell_index", width, height)
                            groundWear[cell] = GroundWear(rows.getInt("wear"), rows.getInt("footsteps"))
                        }
                    }
                }
            }
            return MapSnapshot(width, height, cells, groundWear)
        }

        @Throws(SQLException::class)
        private fun readCommands(connection: Connection): MutableList<ScheduledCommand> {
            val commands: MutableList<ScheduledCommand> = ArrayList<ScheduledCommand>()
            connection.createStatement().use { statement ->
                statement
                    .executeQuery(
                        """
                        SELECT sequence_id, due_tick, command_type, target_x, target_y, terrain_type
                        FROM pending_commands ORDER BY due_tick, sequence_id

                        """
                            .trimIndent()
                    )
                    .use { rows ->
                        while (rows.next()) {
                            if ("SET_TERRAIN" != rows.getString("command_type")) {
                                throw SaveException("Tipo de orden desconocido en la partida")
                            }
                            commands.add(
                                ScheduledCommand(
                                    rows.getLong("due_tick"),
                                    rows.getLong("sequence_id"),
                                    SetTerrain(
                                        rows.getInt("target_x"),
                                        rows.getInt("target_y"),
                                        Terrain.valueOf(rows.getString("terrain_type")),
                                    ),
                                )
                            )
                        }
                    }
            }
            return commands
        }
    }
}
