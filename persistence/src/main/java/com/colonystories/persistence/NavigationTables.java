package com.colonystories.persistence;

import com.colonystories.simulation.Cell;
import com.colonystories.simulation.NavigationSnapshot;
import com.colonystories.simulation.NavigationSnapshot.Visit;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.colonystories.persistence.ColonyTables.cell;
import static com.colonystories.persistence.ColonyTables.index;

final class NavigationTables {
    private NavigationTables() {}

    static void create(Statement sql) throws SQLException {
        sql.execute("""
                CREATE TABLE IF NOT EXISTS colonist_navigation (
                  colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
                  goal INTEGER NOT NULL, step_ticks INTEGER NOT NULL CHECK (step_ticks BETWEEN 0 AND 1))
                """);
        sql.execute("""
                CREATE TABLE IF NOT EXISTS navigation_cells (
                  colonist_id BIGINT NOT NULL REFERENCES colonist_navigation(colonist_id) ON DELETE CASCADE,
                  cell_order INTEGER NOT NULL, cell INTEGER NOT NULL, previous_cell INTEGER,
                  travel_ticks INTEGER, explored BOOLEAN,
                  PRIMARY KEY (colonist_id, cell_order), UNIQUE (colonist_id, cell),
                  CHECK ((travel_ticks IS NULL AND explored IS NULL AND previous_cell IS NULL)
                      OR (travel_ticks >= 0 AND travel_ticks IS NOT NULL AND explored IS NOT NULL)))
                """);
    }

    static void write(Connection db, Map<Long, NavigationSnapshot> states, int width) throws SQLException {
        try (PreparedStatement navigation = db.prepareStatement(
                    "INSERT INTO colonist_navigation (colonist_id, goal, step_ticks) VALUES (?, ?, ?)");
                PreparedStatement cells = db.prepareStatement("""
                    INSERT INTO navigation_cells (colonist_id, cell_order, cell, previous_cell, travel_ticks, explored)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """)) {
            for (var entry : states.entrySet()) {
                long id = entry.getKey();
                NavigationSnapshot state = entry.getValue();
                navigation.setLong(1, id);
                navigation.setInt(2, index(state.goal(), width));
                navigation.setInt(3, state.stepTicks());
                navigation.addBatch();

                cells.setLong(1, id);
                int order = 0;
                for (Cell step : state.route()) {
                    cells.setInt(2, order++);
                    cells.setInt(3, index(step, width));
                    cells.setNull(4, Types.INTEGER);
                    cells.setNull(5, Types.INTEGER);
                    cells.setNull(6, Types.BOOLEAN);
                    cells.addBatch();
                }
                for (Visit visit : state.search()) {
                    cells.setInt(2, order++);
                    cells.setInt(3, index(visit.cell(), width));
                    if (visit.previous() == null) cells.setNull(4, Types.INTEGER);
                    else cells.setInt(4, index(visit.previous(), width));
                    cells.setInt(5, visit.ticks());
                    cells.setBoolean(6, visit.explored());
                    cells.addBatch();
                }
            }
            navigation.executeBatch();
            cells.executeBatch();
        }
    }

    static Map<Long, NavigationSnapshot> read(Connection db, int width, int height) throws SQLException {
        Map<Long, NavigationSnapshot> states = new TreeMap<>();
        try (Statement sql = db.createStatement();
                ResultSet navigation = sql.executeQuery("SELECT colonist_id, goal, step_ticks FROM colonist_navigation");
                PreparedStatement selectCells = db.prepareStatement("""
                    SELECT cell_order, cell, previous_cell, travel_ticks, explored
                    FROM navigation_cells WHERE colonist_id = ? ORDER BY cell_order
                    """)) {
            while (navigation.next()) {
                long id = navigation.getLong("colonist_id");
                List<Cell> route = new ArrayList<>();
                List<Visit> search = new ArrayList<>();
                selectCells.setLong(1, id);
                try (ResultSet cells = selectCells.executeQuery()) {
                    while (cells.next()) {
                        if (cells.getInt("cell_order") != route.size() + search.size()) {
                            throw new SaveException("Faltan casillas de navegación");
                        }
                        Cell current = cell(cells, "cell", width, height);
                        Integer ticks = cells.getObject("travel_ticks", Integer.class);
                        if (ticks == null) route.add(current);
                        else search.add(new Visit(current, cell(cells, "previous_cell", width, height), ticks,
                                cells.getBoolean("explored")));
                    }
                }
                states.put(id, new NavigationSnapshot(cell(navigation, "goal", width, height), route, search,
                        navigation.getInt("step_ticks")));
            }
        }
        return states;
    }
}
