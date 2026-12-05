package com.colonystories.persistence

import com.colonystories.simulation.Cell
import com.colonystories.simulation.NavigationSnapshot
import com.colonystories.simulation.NavigationSnapshot.Visit
import java.sql.Connection
import java.sql.SQLException
import java.sql.Statement
import java.sql.Types
import java.util.TreeMap

internal object NavigationTables {
    @Throws(SQLException::class)
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colonist_navigation (
              colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
              goal INTEGER NOT NULL, step_ticks INTEGER NOT NULL CHECK (step_ticks BETWEEN 0 AND 1))

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS navigation_cells (
              colonist_id BIGINT NOT NULL REFERENCES colonist_navigation(colonist_id) ON DELETE CASCADE,
              cell_order INTEGER NOT NULL, cell INTEGER NOT NULL, previous_cell INTEGER,
              travel_ticks INTEGER, explored BOOLEAN,
              PRIMARY KEY (colonist_id, cell_order), UNIQUE (colonist_id, cell),
              CHECK ((travel_ticks IS NULL AND explored IS NULL AND previous_cell IS NULL)
                  OR (travel_ticks >= 0 AND travel_ticks IS NOT NULL AND explored IS NOT NULL)))

            """
                .trimIndent()
        )
    }

    @Throws(SQLException::class)
    fun write(db: Connection, states: Map<Long, NavigationSnapshot>, width: Int) {
        db.prepareStatement(
                "INSERT INTO colonist_navigation (colonist_id, goal, step_ticks) VALUES (?, ?, ?)"
            )
            .use { navigation ->
                db.prepareStatement(
                        """
                        INSERT INTO navigation_cells (colonist_id, cell_order, cell, previous_cell, travel_ticks, explored)
                        VALUES (?, ?, ?, ?, ?, ?)

                        """
                            .trimIndent()
                    )
                    .use { cells ->
                        for (entry in states.entries) {
                            val id: Long = entry.key
                            val state: NavigationSnapshot = entry.value
                            navigation.setLong(1, id)
                            navigation.setInt(2, ColonyTables.index(state.goal, width))
                            navigation.setInt(3, state.stepTicks)
                            navigation.addBatch()

                            cells.setLong(1, id)
                            var order = 0
                            for (step in state.route) {
                                cells.setInt(2, order++)
                                cells.setInt(3, ColonyTables.index(step, width))
                                cells.setNull(4, Types.INTEGER)
                                cells.setNull(5, Types.INTEGER)
                                cells.setNull(6, Types.BOOLEAN)
                                cells.addBatch()
                            }
                            for (visit in state.search) {
                                cells.setInt(2, order++)
                                cells.setInt(3, ColonyTables.index(visit.cell, width))
                                if (visit.previous == null) cells.setNull(4, Types.INTEGER)
                                else cells.setInt(4, ColonyTables.index(visit.previous, width))
                                cells.setInt(5, visit.ticks)
                                cells.setBoolean(6, visit.explored)
                                cells.addBatch()
                            }
                        }
                        navigation.executeBatch()
                        cells.executeBatch()
                    }
            }
    }

    @Throws(SQLException::class)
    fun read(db: Connection, width: Int, height: Int): MutableMap<Long, NavigationSnapshot> {
        val states: MutableMap<Long, NavigationSnapshot> = TreeMap<Long, NavigationSnapshot>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT colonist_id, goal, step_ticks FROM colonist_navigation").use {
                navigation ->
                db.prepareStatement(
                        """
                        SELECT cell_order, cell, previous_cell, travel_ticks, explored
                        FROM navigation_cells WHERE colonist_id = ? ORDER BY cell_order

                        """
                            .trimIndent()
                    )
                    .use { selectCells ->
                        while (navigation.next()) {
                            val id = navigation.getLong("colonist_id")
                            val route: MutableList<Cell> = ArrayList<Cell>()
                            val search: MutableList<Visit> = ArrayList<Visit>()
                            selectCells.setLong(1, id)
                            selectCells.executeQuery().use { cells ->
                                while (cells.next()) {
                                    if (cells.getInt("cell_order") != route.size + search.size) {
                                        throw SaveException("Faltan casillas de navegación")
                                    }
                                    val current =
                                        ColonyTables.requiredCell(cells, "cell", width, height)
                                    val ticks =
                                        cells.getObject<Int>(
                                            "travel_ticks",
                                            Int::class.javaObjectType,
                                        )
                                    if (ticks == null) route.add(current)
                                    else
                                        search.add(
                                            Visit(
                                                current,
                                                ColonyTables.cell(
                                                    cells,
                                                    "previous_cell",
                                                    width,
                                                    height,
                                                ),
                                                ticks,
                                                cells.getBoolean("explored"),
                                            )
                                        )
                                }
                            }
                            states.put(
                                id,
                                NavigationSnapshot(
                                    ColonyTables.requiredCell(navigation, "goal", width, height),
                                    route,
                                    search,
                                    navigation.getInt("step_ticks"),
                                ),
                            )
                        }
                    }
            }
        }
        return states
    }
}
