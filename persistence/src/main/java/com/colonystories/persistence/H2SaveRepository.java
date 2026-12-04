package com.colonystories.persistence;

import com.colonystories.simulation.MapSnapshot;
import com.colonystories.simulation.ScheduledCommand;
import com.colonystories.simulation.Terrain;
import com.colonystories.simulation.WorldCommand;
import com.colonystories.simulation.WorldSnapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Adaptador JDBC sin servidor, ORM ni conexiones compartidas con el mundo activo. */
public final class H2SaveRepository implements SaveRepository {
    private static final int SCHEMA_VERSION = 12;
    private static final int CONTENT_VERSION = 1;
    private static final String FILE_SUFFIX = ".mv.db";

    @Override
    public void save(Path file, WorldSnapshot snapshot) {
        Objects.requireNonNull(snapshot);
        if (snapshot.colony() != null) snapshot.colony().validate(snapshot.map(), snapshot.nextEntityId(), snapshot.tick());
        Path target = validatePath(file);
        try {
            Files.createDirectories(target.getParent());
            try (Connection connection = open(target, false)) {
                verifyExistingVersion(connection);
                // H2 confirma DDL implícitamente: el esquema se prepara antes de la transacción de datos.
                createSchema(connection);
                connection.setAutoCommit(false);
                try {
                    try (Statement statement = connection.createStatement()) {
                        statement.executeUpdate("DELETE FROM world_metadata");
                    }
                    writeMetadata(connection, snapshot);
                    writeMap(connection, snapshot.map());
                    writeCommands(connection, snapshot.pendingCommands());
                    ColonyTables.write(connection, snapshot.colony(), snapshot.map().width());
                    connection.commit();
                } catch (SQLException | RuntimeException failure) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                    throw failure;
                }
            }
        } catch (SQLException | IOException failure) {
            throw new SaveException("No se pudo guardar la partida: " + target, failure);
        }
    }

    @Override
    public WorldSnapshot load(Path file) {
        Path target = validatePath(file);
        if (!Files.isRegularFile(target)) {
            throw new SaveException("La partida no existe: " + target);
        }
        try (Connection connection = open(target, true)) {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement();
                    ResultSet row = statement.executeQuery("SELECT * FROM world_metadata WHERE singleton = 1")) {
                if (!row.next()) {
                    throw new SaveException("El archivo no contiene una partida confirmada");
                }
                int schema = row.getInt("schema_version");
                verifyVersions(schema, row.getInt("content_version"));
                WorldSnapshot snapshot = new WorldSnapshot(
                        row.getString("world_name"),
                        row.getLong("world_tick"),
                        row.getLong("next_entity_id"),
                        row.getLong("generation_seed"),
                        row.getLong("random_state"),
                        row.getLong("next_command_sequence"),
                        readMap(connection, row.getInt("map_width"), row.getInt("map_height")),
                        readCommands(connection),
                        schema == 1 ? null : ColonyTables.read(connection,
                                row.getInt("map_width"), row.getInt("map_height"), schema));
                if (snapshot.colony() != null) {
                    snapshot.colony().validate(snapshot.map(), snapshot.nextEntityId(), snapshot.tick());
                }
                if (schema == 2) snapshot = snapshot.withLegacyFoodSupplies();
                if (schema < 11) snapshot = snapshot.withStartingRocks();
                connection.commit();
                return snapshot;
            }
        } catch (SQLException | IllegalArgumentException | ArithmeticException failure) {
            throw new SaveException("La partida no se pudo cargar o es inconsistente: " + target, failure);
        }
    }

    public record SavedColony(Path file, String name, java.time.Instant savedAt) {}

    /** The in-file timestamp is unaffected by visiting the recovery screen. */
    public List<SavedColony> colonies(Path directory) {
        if (!Files.isDirectory(directory)) return List.of();
        List<SavedColony> result = new ArrayList<>();
        try (var files = Files.newDirectoryStream(directory, "*" + FILE_SUFFIX)) {
            for (Path file : files) {
                if (!Files.isRegularFile(file)) continue;
                try (Connection db = open(validatePath(file), true);
                     PreparedStatement sql = db.prepareStatement("""
                             SELECT world_name, saved_at FROM world_metadata JOIN colony ON singleton = world_id
                             WHERE schema_version BETWEEN 2 AND ? AND content_version = ?
                             """)) {
                    sql.setInt(1, SCHEMA_VERSION);
                    sql.setInt(2, CONTENT_VERSION);
                    try (ResultSet row = sql.executeQuery()) {
                        if (row.next()) result.add(new SavedColony(file, row.getString(1), row.getTimestamp(2).toInstant()));
                    }
                } catch (SQLException | IllegalArgumentException ignored) {
                    // An old technical scenario or an unreadable file must not hide the other colonies.
                }
            }
        } catch (IOException failure) {
            throw new SaveException("No se pudo leer la carpeta de partidas", failure);
        }
        result.sort(java.util.Comparator.comparing(SavedColony::savedAt).reversed()
                .thenComparing(entry -> entry.file().toString()));
        return List.copyOf(result);
    }

    private static Connection open(Path file, boolean mustExist) throws SQLException {
        String path = file.toString();
        String base = path.substring(0, path.length() - FILE_SUFFIX.length());
        String options = mustExist ? ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r" : ";WRITE_DELAY=0";
        return DriverManager.getConnection("jdbc:h2:file:" + base + options, "sa", "");
    }

    private static Path validatePath(Path file) {
        Path target = Objects.requireNonNull(file).toAbsolutePath().normalize();
        if (target.getFileName() == null
                || !target.getFileName().toString().endsWith(FILE_SUFFIX)
                || target.getFileName().toString().length() <= FILE_SUFFIX.length()
                || target.toString().contains(";")) {
            throw new IllegalArgumentException("Usar un archivo .mv.db sin ';' en su ruta");
        }
        return target;
    }

    private static void verifyExistingVersion(Connection connection) throws SQLException {
        try (ResultSet tables = connection.getMetaData().getTables(null, "PUBLIC", "WORLD_METADATA", null)) {
            if (!tables.next()) {
                return;
            }
        }
        try (Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery(
                        "SELECT schema_version, content_version FROM world_metadata WHERE singleton = 1")) {
            if (row.next()) {
                verifyVersions(row.getInt(1), row.getInt(2));
            }
        }
    }

    private static void verifyVersions(int schema, int content) {
        if (schema < 1 || schema > SCHEMA_VERSION || content != CONTENT_VERSION) {
            throw new SaveException("Versión incompatible de partida: esquema " + schema
                    + ", contenido " + content + "; esperados " + SCHEMA_VERSION + "/" + CONTENT_VERSION);
        }
    }

    private static void createSchema(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("""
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
                    """);
            ColonyTables.create(statement);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS map_cells (
                        cell_index INTEGER PRIMARY KEY CHECK (cell_index >= 0),
                        world_id INTEGER NOT NULL CHECK (world_id = 1)
                            REFERENCES world_metadata(singleton) ON DELETE CASCADE,
                        terrain_type VARCHAR(16) NOT NULL
                            CHECK (terrain_type IN ('SOIL', 'GRASS', 'SAND', 'STONE', 'WATER'))
                    )
                    """);
            statement.execute("""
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
                    """);
        }
    }

    private static void writeMetadata(Connection connection, WorldSnapshot snapshot) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO world_metadata
                (singleton, schema_version, content_version, world_name, world_tick, next_entity_id,
                 generation_seed, random_state, next_command_sequence, map_width, map_height)
                VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setInt(1, SCHEMA_VERSION);
            statement.setInt(2, CONTENT_VERSION);
            statement.setString(3, snapshot.name());
            statement.setLong(4, snapshot.tick());
            statement.setLong(5, snapshot.nextEntityId());
            statement.setLong(6, snapshot.generationSeed());
            statement.setLong(7, snapshot.randomState());
            statement.setLong(8, snapshot.nextCommandSequence());
            statement.setInt(9, snapshot.map().width());
            statement.setInt(10, snapshot.map().height());
            statement.executeUpdate();
        }
    }

    private static void writeMap(Connection connection, MapSnapshot map) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO map_cells (cell_index, world_id, terrain_type) VALUES (?, 1, ?)")) {
            for (int i = 0; i < map.terrain().size(); i++) {
                statement.setInt(1, i);
                statement.setString(2, map.terrain().get(i).name());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private static void writeCommands(Connection connection, List<ScheduledCommand> commands)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO pending_commands
                (sequence_id, world_id, due_tick, command_type, target_x, target_y, terrain_type)
                VALUES (?, 1, ?, 'SET_TERRAIN', ?, ?, ?)
                """)) {
            for (ScheduledCommand scheduled : commands) {
                switch (scheduled.command()) {
                    case WorldCommand.SetTerrain change -> {
                        statement.setLong(1, scheduled.sequence());
                        statement.setLong(2, scheduled.tick());
                        statement.setInt(3, change.x());
                        statement.setInt(4, change.y());
                        statement.setString(5, change.terrain().name());
                    }
                }
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private static MapSnapshot readMap(Connection connection, int width, int height) throws SQLException {
        List<Terrain> cells = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT cell_index, terrain_type FROM map_cells ORDER BY cell_index")) {
            while (rows.next()) {
                if (rows.getInt(1) != cells.size()) {
                    throw new SaveException("La grilla tiene casillas ausentes o índices inválidos");
                }
                cells.add(Terrain.valueOf(rows.getString(2)));
            }
        }
        return new MapSnapshot(width, height, cells);
    }

    private static List<ScheduledCommand> readCommands(Connection connection) throws SQLException {
        List<ScheduledCommand> commands = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("""
                        SELECT sequence_id, due_tick, command_type, target_x, target_y, terrain_type
                        FROM pending_commands ORDER BY due_tick, sequence_id
                        """)) {
            while (rows.next()) {
                if (!"SET_TERRAIN".equals(rows.getString("command_type"))) {
                    throw new SaveException("Tipo de orden desconocido en la partida");
                }
                commands.add(new ScheduledCommand(rows.getLong("due_tick"), rows.getLong("sequence_id"),
                        new WorldCommand.SetTerrain(rows.getInt("target_x"), rows.getInt("target_y"),
                                Terrain.valueOf(rows.getString("terrain_type")))));
            }
        }
        return commands;
    }
}
