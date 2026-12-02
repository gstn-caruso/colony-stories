package com.colonystories.persistence;

import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.*;

import java.sql.*;
import java.util.*;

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
    }

    static void write(Connection db, ColonySnapshot colony, int width) throws SQLException {
        if (colony == null) return;
        try (Statement sql = db.createStatement()) {
            sql.executeUpdate("INSERT INTO colony(world_id) VALUES (1)");
        }
        try (PreparedStatement row =
                db.prepareStatement(
                        """
                        INSERT INTO colony_tiles(world_id, cell, marked, chopping, wood, stockpile)
                        VALUES (1, ?, ?, ?, ?, ?)
                        """)) {
            Set<Cell> cells = new TreeSet<>(colony.trees().keySet());
            cells.addAll(colony.piles().keySet());
            cells.addAll(colony.stockpiles());
            for (Cell cell : cells) {
                Tree tree = colony.trees().get(cell);
                row.setInt(1, index(cell, width));
                row.setObject(2, tree == null ? null : tree.marked());
                row.setObject(3, tree == null ? null : tree.progress());
                row.setInt(4, colony.piles().getOrDefault(cell, 0));
                row.setBoolean(5, colony.stockpiles().contains(cell));
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row =
                db.prepareStatement(
                        """
                        INSERT INTO buildings(world_id,id,kind,origin,rotation,complete,delivered,progress,condition_points)
                        VALUES (1,?,?,?,?,?,?,?,?)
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
                row.addBatch();
            }
            row.executeBatch();
        }
        try (PreparedStatement row =
                db.prepareStatement(
                        """
                        INSERT INTO colonists(world_id,id,person_name,position,role_name,cargo,action_name,
                                              building_id,source_cell,destination_cell,units)
                        VALUES (1,?,?,?,?,?,?,?,?,?,?)
                        """)) {
            for (Colonist person : colony.colonists()) {
                Job job = person.job();
                row.setLong(1, person.id());
                row.setString(2, person.name());
                row.setInt(3, index(person.position(), width));
                row.setString(4, person.role().name());
                row.setInt(5, person.cargo());
                row.setString(6, job.action().name());
                row.setLong(7, job.buildingId());
                row.setObject(8, job.source() == null ? null : index(job.source(), width));
                row.setObject(
                        9, job.destination() == null ? null : index(job.destination(), width));
                row.setInt(10, job.units());
                row.addBatch();
            }
            row.executeBatch();
        }
    }

    static ColonySnapshot read(Connection db, int width, int height) throws SQLException {
        try (Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT world_id FROM colony")) {
            if (!rows.next()) return null;
        }
        Map<Cell, Tree> trees = new TreeMap<>();
        Map<Cell, Integer> piles = new TreeMap<>();
        Set<Cell> zones = new TreeSet<>();
        try (Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT * FROM colony_tiles")) {
            while (rows.next()) {
                Cell cell = cell(rows, "cell", width, height);
                Boolean marked = rows.getObject("marked", Boolean.class);
                if (marked != null) trees.put(cell, new Tree(marked, rows.getInt("chopping")));
                int wood = rows.getInt("wood");
                if (wood != 0) piles.put(cell, wood);
                if (rows.getBoolean("stockpile")) zones.add(cell);
            }
        }
        List<Building> buildings = new ArrayList<>();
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
                                rows.getInt("condition_points")));
            }
        }
        List<Colonist> people = new ArrayList<>();
        try (Statement sql = db.createStatement();
                ResultSet rows = sql.executeQuery("SELECT * FROM colonists ORDER BY id")) {
            while (rows.next()) {
                Job job =
                        new Job(
                                Action.valueOf(rows.getString("action_name")),
                                rows.getLong("building_id"),
                                cell(rows, "source_cell", width, height),
                                cell(rows, "destination_cell", width, height),
                                rows.getInt("units"));
                people.add(
                        new Colonist(
                                rows.getLong("id"),
                                rows.getString("person_name"),
                                cell(rows, "position", width, height),
                                Role.valueOf(rows.getString("role_name")),
                                rows.getInt("cargo"),
                                job));
            }
        }
        return new ColonySnapshot(trees, piles, zones, buildings, people);
    }

    private static int index(Cell cell, int width) {
        return cell.y() * width + cell.x();
    }

    private static Cell cell(ResultSet row, String column, int width, int height)
            throws SQLException {
        Integer value = row.getObject(column, Integer.class);
        if (value == null) return null;
        if (value < 0 || value >= Math.multiplyExact(width, height))
            throw new SaveException("Casilla inválida");
        return new Cell(value % width, value / width);
    }
}
