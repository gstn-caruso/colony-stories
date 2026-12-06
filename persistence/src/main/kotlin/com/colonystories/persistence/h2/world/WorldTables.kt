package com.colonystories.persistence.h2.world

import com.colonystories.persistence.h2.jdbc.RowChanges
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

    fun collect(changes: RowChanges, snapshot: WorldSnapshot, schema: Int, content: Int) {
        changes.table(
            "world_metadata", "singleton",
            "schema_version, content_version, world_name, world_tick, next_entity_id, generation_seed, " +
                "random_state, next_command_sequence, map_width, map_height",
        ).add(
            1, schema, content, snapshot.name, snapshot.tick, snapshot.nextEntityId,
            snapshot.generationSeed, snapshot.randomState, snapshot.nextCommandSequence,
            snapshot.map.width, snapshot.map.height,
        )

        val map = snapshot.map
        val cells = changes.table("map_cells", "cell_index", "world_id, terrain_type")
        map.terrain.forEachIndexed { index, terrain -> cells.add(index, 1, terrain.name) }
        val wear = changes.table("ground_wear", "cell_index", "wear, footsteps")
        for ((cell, ground) in map.groundWear) {
            wear.add(Columns.index(cell, map.width), ground.wear, ground.footsteps)
        }

        val commands = changes.table(
            "pending_commands", "sequence_id", "world_id, due_tick, command_type, target_x, target_y, terrain_type",
        )
        for (scheduled in snapshot.pendingCommands) {
            when (val command = scheduled.command) {
                is SetTerrain -> commands.add(scheduled.sequence, 1, scheduled.tick, "SET_TERRAIN", command.x, command.y, command.terrain.name)
            }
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
