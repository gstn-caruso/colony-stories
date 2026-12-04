package com.colonystories.persistence;

import com.colonystories.economy.internal.Bush;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Rock;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.economy.internal.Tree;

import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.*;
import com.colonystories.simulation.MindState;
import com.colonystories.economy.internal.FoodPlot;

import java.sql.*;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

final class ColonyTables {
    private ColonyTables() {}

    static void create(Statement sql) throws SQLException {
        sql.execute(
                """
                CREATE TABLE IF NOT EXISTS colony (
                  world_id INTEGER PRIMARY KEY REFERENCES world_metadata(singleton) ON DELETE CASCADE,
                  saved_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL)
                """);
        sql.execute(
                """
                CREATE TABLE IF NOT EXISTS colony_tiles (
                  world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                  cell INTEGER PRIMARY KEY, marked BOOLEAN, chopping INTEGER, wood INTEGER NOT NULL,
                  stockpile BOOLEAN NOT NULL)
                """);
        sql.execute(
                """
                CREATE TABLE IF NOT EXISTS buildings (
                  world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                  id BIGINT PRIMARY KEY, kind VARCHAR NOT NULL, origin INTEGER NOT NULL,
                  rotation INTEGER NOT NULL, complete BOOLEAN NOT NULL, delivered INTEGER NOT NULL,
                  progress INTEGER NOT NULL, condition_points INTEGER NOT NULL)
                """);
        sql.execute(
                """
                CREATE TABLE IF NOT EXISTS colonists (
                  world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                  id BIGINT PRIMARY KEY, person_name VARCHAR NOT NULL, position INTEGER NOT NULL,
                  role_name VARCHAR NOT NULL, cargo INTEGER NOT NULL, action_name VARCHAR NOT NULL,
                  building_id BIGINT NOT NULL, source_cell INTEGER, destination_cell INTEGER, units INTEGER NOT NULL)
                """);
        // Keep the original fields readable if a write fails after H2 commits the schema changes.
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS bush_marked BOOLEAN");
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS bush_units INTEGER");
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS stack_kind VARCHAR");
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS stack_units INTEGER");
        sql.execute("ALTER TABLE colony_tiles ADD COLUMN IF NOT EXISTS stock_filter VARCHAR");
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS cargo_kind VARCHAR");
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS job_kind VARCHAR");
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS hunger INTEGER");
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS health INTEGER");
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS fatigue INTEGER");
        sql.execute("ALTER TABLE buildings ADD COLUMN IF NOT EXISTS owner_id BIGINT DEFAULT 0 NOT NULL");
        sql.execute("ALTER TABLE buildings ADD COLUMN IF NOT EXISTS door_state VARCHAR");
        sql.execute("ALTER TABLE buildings ADD COLUMN IF NOT EXISTS dismantle_progress INTEGER");
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS boldness_adjustment INTEGER");
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS generosity_adjustment INTEGER");
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS choice_reason VARCHAR");
        sql.execute("""
                CREATE TABLE IF NOT EXISTS paused_jobs (
                  colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
                  action_name VARCHAR NOT NULL, building_id BIGINT NOT NULL, source_cell INTEGER,
                  destination_cell INTEGER, units INTEGER NOT NULL, resource_kind VARCHAR)
                """);
        sql.execute("ALTER TABLE paused_jobs ADD COLUMN IF NOT EXISTS choice_reason VARCHAR");
        sql.execute("""
                CREATE TABLE IF NOT EXISTS food_plots (
                  world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                  cell INTEGER PRIMARY KEY, kind VARCHAR NOT NULL,
                  growth INTEGER NOT NULL, moisture INTEGER NOT NULL, harvest_units INTEGER NOT NULL)
                """);
        sql.execute("""
                CREATE TABLE IF NOT EXISTS profession_slots (
                  world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                  role_name VARCHAR NOT NULL, slots INTEGER NOT NULL CHECK (slots > 0),
                  PRIMARY KEY (world_id, role_name))
                """);
        sql.execute("""
                CREATE TABLE IF NOT EXISTS profession_experience (
                  colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
                  role_name VARCHAR NOT NULL, points INTEGER NOT NULL CHECK (points > 0),
                  PRIMARY KEY (colonist_id, role_name))
                """);
        sql.execute("""
                CREATE TABLE IF NOT EXISTS colony_rocks (
                  world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                  cell INTEGER PRIMARY KEY, marked BOOLEAN NOT NULL, progress INTEGER NOT NULL)
                """);
        sql.execute("""
                CREATE TABLE IF NOT EXISTS pending_returns (
                  world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                  queue_index INTEGER PRIMARY KEY, cell INTEGER NOT NULL, kind VARCHAR NOT NULL,
                  units INTEGER NOT NULL)
                """);
        ScarcityTables.create(sql);
        MindTables.create(sql);
        NavigationTables.create(sql);
    }

    static void write(Connection db, ColonySnapshot colony, int width) throws SQLException {
        if (colony == null) return;
        try (Statement sql = db.createStatement()) {
            sql.executeUpdate("INSERT INTO colony(world_id) VALUES (1)");
        }
        try (PreparedStatement row =
                db.prepareStatement(
                        """
                        INSERT INTO colony_tiles(world_id, cell, marked, chopping, wood, stockpile,
                                                 bush_marked, bush_units, stack_kind, stack_units, stock_filter)
                        VALUES (1, ?, ?, ?, 0, FALSE, ?, ?, ?, ?, ?)
                        """)) {
            Set<Cell> cells = new TreeSet<>(colony.trees().keySet());
            cells.addAll(colony.bushes().keySet());
            cells.addAll(colony.piles().keySet());
            cells.addAll(colony.stockpiles().keySet());
            for (Cell cell : cells) {
                Tree tree = colony.trees().get(cell);
                Bush bush = colony.bushes().get(cell);
                ItemStack stack = colony.piles().get(cell);
                row.setInt(1, index(cell, width));
                row.setObject(2, tree == null ? null : tree.marked());
                row.setObject(3, tree == null ? null : tree.progress());
                row.setObject(4, bush == null ? null : bush.marked());
                row.setObject(5, bush == null ? null : bush.units());
                row.setString(6, stack == null ? null : stack.resource().name());
                row.setObject(7, stack == null ? null : stack.units());
                row.setString(8, name(colony.stockpiles().get(cell)));
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row =
                db.prepareStatement(
                        """
                        INSERT INTO buildings(world_id,id,kind,origin,rotation,complete,delivered,progress,
                                              condition_points,owner_id,door_state,dismantle_progress)
                        VALUES (1,?,?,?,?,?,?,?,?,?,?,?)
                        """)) {
            for (Building site : colony.buildings()) {
                row.setLong(1, site.id());
                row.setString(2, site.type().name());
                row.setInt(3, index(site.origin(), width));
                row.setInt(4, site.rotation());
                row.setBoolean(5, site.complete());
                row.setInt(6, site.delivered());
                row.setInt(7, site.progress());
                row.setInt(8, site.condition());
                row.setLong(9, site.ownerId());
                row.setString(10, name(colony.doors().get(site.id())));
                row.setObject(11, colony.dismantling().get(site.id()));
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row =
                db.prepareStatement(
                        """
                        INSERT INTO colonists(world_id,id,person_name,position,role_name,cargo,action_name,
                                              building_id,source_cell,destination_cell,units,job_kind,choice_reason,
                                              cargo_kind,hunger,health,boldness_adjustment,fatigue,generosity_adjustment)
                        VALUES (1,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """)) {
            for (Colonist person : colony.colonists()) {
                row.setLong(1, person.id());
                row.setString(2, person.name());
                row.setInt(3, index(person.position(), width));
                row.setString(4, person.role().name());
                row.setInt(5, person.cargo());
                writeJob(row, 6, person.job(), width);
                row.setString(13, name(person.cargoType()));
                row.setInt(14, person.hunger());
                row.setInt(15, person.health());
                row.setInt(16, person.boldnessAdjustment());
                row.setInt(17, person.fatigue());
                row.setInt(18, person.scarcity().generosityAdjustment());
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row = db.prepareStatement("""
                INSERT INTO paused_jobs(colonist_id,action_name,building_id,source_cell,destination_cell,
                                        units,resource_kind,choice_reason) VALUES (?,?,?,?,?,?,?,?)
                """)) {
            for (Colonist person : colony.colonists()) {
                if (person.pausedJob().equals(Job.IDLE)) continue;
                row.setLong(1, person.id());
                writeJob(row, 2, person.pausedJob(), width);
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row = db.prepareStatement("""
                INSERT INTO food_plots(world_id,cell,kind,growth,moisture,harvest_units)
                VALUES (1,?,?,?,?,?)
                """)) {
            for (var entry : colony.foodPlots().entrySet()) {
                FoodPlot plot = entry.getValue();
                row.setInt(1, index(entry.getKey(), width));
                row.setString(2, plot.kind().name());
                row.setInt(3, plot.growth());
                row.setInt(4, plot.moisture());
                row.setInt(5, plot.units());
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row = db.prepareStatement("""
                INSERT INTO profession_slots(world_id, role_name, slots) VALUES (1,?,?)
                """)) {
            for (var entry : colony.professionSlots().entrySet()) {
                row.setString(1, entry.getKey().name());
                row.setInt(2, entry.getValue());
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row = db.prepareStatement("""
                INSERT INTO profession_experience(colonist_id, role_name, points) VALUES (?,?,?)
                """)) {
            for (Colonist person : colony.colonists()) {
                for (var entry : person.experience().entrySet()) {
                    row.setLong(1, person.id());
                    row.setString(2, entry.getKey().name());
                    row.setInt(3, entry.getValue());
                    row.addBatch();
                }
            }
            row.executeBatch();
        }
        ScarcityTables.write(db, colony.colonists(), width);
        MindTables.write(db, colony.colonists(), width);
        NavigationTables.write(db, colony.navigation(), width);
        writeConstructionResources(db, colony, width);
    }

    private static void writeConstructionResources(Connection db, ColonySnapshot colony, int width) throws SQLException {
        try (PreparedStatement row = db.prepareStatement(
                "INSERT INTO colony_rocks(world_id,cell,marked,progress) VALUES (1,?,?,?)")) {
            for (var entry : colony.rocks().entrySet()) {
                row.setInt(1, index(entry.getKey(), width));
                row.setBoolean(2, entry.getValue().marked());
                row.setInt(3, entry.getValue().progress());
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row = db.prepareStatement(
                "INSERT INTO pending_returns(world_id,queue_index,cell,kind,units) VALUES (1,?,?,?,?)")) {
            for (int index = 0; index < colony.pendingReturns().size(); index++) {
                PendingReturn pending = colony.pendingReturns().get(index);
                row.setInt(1, index);
                row.setInt(2, index(pending.anchor(), width));
                row.setString(3, pending.material().name());
                row.setInt(4, pending.units());
                row.addBatch();
            }
            row.executeBatch();
        }
    }

    static void writeJob(PreparedStatement row, int start, Job job, int width) throws SQLException {
        row.setString(start, job.action().name());
        row.setLong(start + 1, job.buildingId());
        row.setObject(start + 2, job.source() == null ? null : index(job.source(), width));
        row.setObject(start + 3, job.destination() == null ? null : index(job.destination(), width));
        row.setInt(start + 4, job.units());
        row.setString(start + 5, name(job.resource()));
        row.setString(start + 6, job.reason().name());
    }

    static ColonySnapshot read(Connection db, int width, int height, int schema) throws SQLException {
        boolean legacy = schema == 2;
        try (Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT world_id FROM colony")) {
            if (!rows.next()) return null;
        }
        Map<Cell, Tree> trees = new TreeMap<>();
        Map<Cell, Bush> bushes = new TreeMap<>();
        Map<Cell, ItemStack> piles = new TreeMap<>();
        Map<Cell, Stockpile> zones = new TreeMap<>();
        try (Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT * FROM colony_tiles")) {
            while (rows.next()) {
                Cell cell = cell(rows, "cell", width, height);
                Boolean marked = rows.getObject("marked", Boolean.class);
                if (marked != null) trees.put(cell, new Tree(marked, rows.getInt("chopping")));
                if (legacy) {
                    int wood = rows.getInt("wood");
                    if (wood != 0) piles.put(cell, new ItemStack(Resource.WOOD, wood));
                    if (rows.getBoolean("stockpile")) zones.put(cell, Stockpile.WOOD);
                    continue;
                }
                Boolean bushMarked = rows.getObject("bush_marked", Boolean.class);
                Integer bushUnits = rows.getObject("bush_units", Integer.class);
                if ((bushMarked == null) != (bushUnits == null))
                    throw new SaveException("Datos de arbusto incompletos");
                if (bushMarked != null) bushes.put(cell, new Bush(bushMarked, bushUnits));
                Resource kind = resource(rows.getString("stack_kind"));
                Integer stackUnits = rows.getObject("stack_units", Integer.class);
                if ((kind == null) != (stackUnits == null))
                    throw new SaveException("Datos de pila incompletos");
                if (kind != null) piles.put(cell, new ItemStack(kind, stackUnits));
                String filter = rows.getString("stock_filter");
                if (filter != null) zones.put(cell, Stockpile.valueOf(filter));
            }
        }
        List<Building> buildings = new ArrayList<>();
        Map<Long, DoorState> doors = new TreeMap<>();
        Map<Long, Integer> dismantling = new TreeMap<>();
        try (Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT * FROM buildings ORDER BY id")) {
            while (rows.next()) {
                buildings.add(
                        new Building(
                                rows.getLong("id"),
                                BuildingType.valueOf(rows.getString("kind")),
                                cell(rows, "origin", width, height),
                                rows.getInt("rotation"),
                                rows.getBoolean("complete"),
                                rows.getInt("delivered"),
                                rows.getInt("progress"),
                                rows.getInt("condition_points"),
                                schema < 10 ? 0 : rows.getLong("owner_id")));
                if (schema >= 11) {
                    long id = rows.getLong("id");
                    String door = rows.getString("door_state");
                    if (door != null) doors.put(id, DoorState.valueOf(door));
                    Integer progress = rows.getObject("dismantle_progress", Integer.class);
                    if (progress != null) dismantling.put(id, progress);
                }
            }
        }
        Map<Long, Job> paused = new TreeMap<>();
        if (!legacy) {
            try (Statement sql = db.createStatement();
                    ResultSet rows = sql.executeQuery("SELECT * FROM paused_jobs")) {
                while (rows.next()) {
                    paused.put(rows.getLong("colonist_id"),
                            readJob(rows, width, height, resource(rows.getString("resource_kind")), schema));
                }
            }
        }
        Map<Role, Integer> slots = new EnumMap<>(Role.class);
        Map<Long, Map<Role, Integer>> experience = new TreeMap<>();
        if (schema >= 5) {
            try (Statement sql = db.createStatement();
                    ResultSet rows = sql.executeQuery("SELECT role_name, slots FROM profession_slots")) {
                while (rows.next()) slots.put(Role.valueOf(rows.getString("role_name")), rows.getInt("slots"));
            }
            try (Statement sql = db.createStatement();
                    ResultSet rows = sql.executeQuery("SELECT * FROM profession_experience")) {
                while (rows.next()) {
                    experience.computeIfAbsent(rows.getLong("colonist_id"), id -> new EnumMap<>(Role.class))
                            .put(Role.valueOf(rows.getString("role_name")), rows.getInt("points"));
                }
            }
        }
        List<Colonist> people = new ArrayList<>();
        var scarcity = schema < 8 ? ScarcityTables.Histories.EMPTY : ScarcityTables.read(db, width, height, schema);
        var minds = schema < 13 ? Map.<Long, MindState>of() : MindTables.read(db, width, height, schema);
        try (Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT * FROM colonists ORDER BY id")) {
            while (rows.next()) {
                Job job = readJob(rows, width, height, legacy
                        ? (rows.getInt("units") == 0 ? null : Resource.WOOD)
                        : resource(rows.getString("job_kind")), schema);
                long id = rows.getLong("id");
                int cargo = rows.getInt("cargo");
                people.add(
                        new Colonist(
                                id,
                                rows.getString("person_name"),
                                cell(rows, "position", width, height),
                                Role.valueOf(rows.getString("role_name")),
                                legacy ? (cargo == 0 ? null : Resource.WOOD) : resource(rows.getString("cargo_kind")),
                                cargo,
                                job,
                                legacy ? 0 : requiredInt(rows, "hunger"),
                                legacy ? ColonySnapshot.MAX_HEALTH : requiredInt(rows, "health"),
                                paused.getOrDefault(id, Job.IDLE),
                                experience.getOrDefault(id, Map.of()),
                                schema < 6 ? 0 : requiredInt(rows, "boldness_adjustment"),
                                schema < 7 ? 0 : requiredInt(rows, "fatigue"),
                                scarcity.forColonist(id, schema < 9 ? 0 : requiredInt(rows, "generosity_adjustment")),
                                minds.getOrDefault(id, MindState.EMPTY)));
            }
        }
        Map<Cell, FoodPlot> foodPlots = new TreeMap<>();
        if (schema >= 4) {
            try (Statement sql = db.createStatement();
                    ResultSet rows = sql.executeQuery("SELECT * FROM food_plots")) {
                while (rows.next()) {
                    foodPlots.put(cell(rows, "cell", width, height),
                            new FoodPlot(FoodPlot.Kind.valueOf(rows.getString("kind")), rows.getInt("growth"),
                                    rows.getInt("moisture"), rows.getInt("harvest_units")));
                }
            }
        }
        if (schema < 11) return new ColonySnapshot(trees, bushes, piles, zones, buildings, people, foodPlots, slots);
        Map<Cell, Rock> rocks = new TreeMap<>();
        try (Statement sql = db.createStatement(); ResultSet rows = sql.executeQuery("SELECT * FROM colony_rocks")) {
            while (rows.next()) {
                rocks.put(cell(rows, "cell", width, height), new Rock(rows.getBoolean("marked"), rows.getInt("progress")));
            }
        }
        List<PendingReturn> pending = new ArrayList<>();
        try (Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT * FROM pending_returns ORDER BY queue_index")) {
            while (rows.next()) {
                pending.add(new PendingReturn(cell(rows, "cell", width, height), resource(rows.getString("kind")),
                        rows.getInt("units")));
            }
        }
        return new ColonySnapshot(trees, bushes, piles, zones, buildings, people, foodPlots, slots,
                rocks, doors, dismantling, pending, schema < 12 ? Map.of() : NavigationTables.read(db, width, height));
    }

    static Job readJob(ResultSet row, int width, int height, Resource resource, int schema) throws SQLException {
        Action action = Action.valueOf(row.getString("action_name"));
        long building = row.getLong("building_id");
        Cell source = cell(row, "source_cell", width, height);
        Cell destination = cell(row, "destination_cell", width, height);
        int units = row.getInt("units");
        if (schema < 6) return new Job(action, building, source, destination, units, resource);
        String reason = row.getString("choice_reason");
        if (reason == null) throw new SaveException("Falta el motivo de la tarea");
        return new Job(action, building, source, destination, units, resource, JobReason.valueOf(reason));
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static Resource resource(String name) {
        return name == null ? null : Resource.valueOf(name);
    }

    static int requiredInt(ResultSet rows, String column) throws SQLException {
        int value = rows.getInt(column);
        if (rows.wasNull()) throw new SaveException("Falta el dato " + column);
        return value;
    }

    static int index(Cell cell, int width) {
        return cell.y() * width + cell.x();
    }

    static Cell cell(ResultSet row, String column, int width, int height)
            throws SQLException {
        Integer value = row.getObject(column, Integer.class);
        if (value == null) return null;
        if (value < 0 || value >= Math.multiplyExact(width, height))
            throw new SaveException("Casilla inválida");
        return new Cell(value % width, value / width);
    }
}
