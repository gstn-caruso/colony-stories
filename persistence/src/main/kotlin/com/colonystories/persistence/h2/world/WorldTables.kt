package com.colonystories.persistence.h2.world

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.GroundWear
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.ScheduledCommand
import com.colonystories.simulation.world.WorldCommand.SetTerrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.usecases.saves.SaveException
import java.sql.Connection
import java.sql.SQLException

/** Traduce el reloj, el terreno y las órdenes pendientes a las tablas del mundo. */
internal object WorldTables {
    @Throws(SQLException::class)
    fun create(connection: Connection) {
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
    fun writeMetadata(connection: Connection, snapshot: WorldSnapshot, schema: Int, content: Int) {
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
                statement.setInt(1, schema)
                statement.setInt(2, content)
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
    fun writeMap(connection: Connection, map: MapSnapshot) {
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
                statement.setInt(1, Columns.index(cell, map.width))
                statement.setInt(2, wear.wear)
                statement.setInt(3, wear.footsteps)
                statement.addBatch()
            }
            statement.executeBatch()
        }
    }

    @Throws(SQLException::class)
    fun writeCommands(connection: Connection, commands: List<ScheduledCommand>) {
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
    fun readMap(connection: Connection, width: Int, height: Int): MapSnapshot {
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
            statement.executeQuery("SELECT cell_index, wear, footsteps FROM ground_wear").use { rows ->
                while (rows.next()) {
                    val cell = Columns.requiredCell(rows, "cell_index", width, height)
                    groundWear[cell] = GroundWear(rows.getInt("wear"), rows.getInt("footsteps"))
                }
            }
        }
        return MapSnapshot(width, height, cells, groundWear)
    }

    @Throws(SQLException::class)
    fun readCommands(connection: Connection): MutableList<ScheduledCommand> {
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
