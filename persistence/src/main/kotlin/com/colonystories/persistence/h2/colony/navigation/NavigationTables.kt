package com.colonystories.persistence.h2.colony.navigation

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.NavigationSnapshot
import com.colonystories.simulation.navigation.NavigationSnapshot.Visit
import com.colonystories.usecases.saves.SaveException
import java.sql.Connection
import java.sql.SQLException
import java.sql.Statement
import java.sql.Types
import java.util.TreeMap

internal object NavigationTables {
    enum class Owner(val id: String, val entity: String, val navigation: String, val cells: String) {
        COLONIST("colonist_id", "colonists", "colonist_navigation", "navigation_cells"),
        HEN("hen_id", "hens", "hen_navigation", "hen_navigation_cells"),
    }

    @Throws(SQLException::class)
    fun create(sql: Statement, owner: Owner = Owner.COLONIST) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS ${owner.navigation} (
              ${owner.id} BIGINT PRIMARY KEY REFERENCES ${owner.entity}(id) ON DELETE CASCADE,
              goal INTEGER NOT NULL, step_ticks INTEGER NOT NULL CHECK (step_ticks BETWEEN 0 AND 99))

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS ${owner.cells} (
              ${owner.id} BIGINT NOT NULL REFERENCES ${owner.navigation}(${owner.id}) ON DELETE CASCADE,
              cell_order INTEGER NOT NULL, cell INTEGER NOT NULL, previous_cell INTEGER,
              travel_ticks INTEGER, explored BOOLEAN,
              marked_steps INTEGER NOT NULL CHECK (marked_steps BETWEEN 0 AND COALESCE(travel_ticks, 0)),
              PRIMARY KEY (${owner.id}, cell_order), UNIQUE (${owner.id}, cell),
              CHECK ((travel_ticks IS NULL AND explored IS NULL AND previous_cell IS NULL)
                  OR (travel_ticks >= 0 AND travel_ticks IS NOT NULL AND explored IS NOT NULL)))

            """
                .trimIndent()
        )
    }

    @Throws(SQLException::class)
    fun write(db: Connection, states: Map<Long, NavigationSnapshot>, width: Int, owner: Owner = Owner.COLONIST) {
        db.prepareStatement(
                "INSERT INTO ${owner.navigation} (${owner.id}, goal, step_ticks) VALUES (?, ?, ?)"
            )
            .use { navigation ->
                db.prepareStatement(
                        """
                        INSERT INTO ${owner.cells}
                        (${owner.id}, cell_order, cell, previous_cell, travel_ticks, explored, marked_steps)
                        VALUES (?, ?, ?, ?, ?, ?, ?)

                        """
                            .trimIndent()
                    )
                    .use { cells ->
                        for (entry in states.entries) {
                            val id: Long = entry.key
                            val state: NavigationSnapshot = entry.value
                            navigation.setLong(1, id)
                            navigation.setInt(2, Columns.index(state.goal, width))
                            navigation.setInt(3, state.stepTicks)
                            navigation.addBatch()

                            cells.setLong(1, id)
                            var order = 0
                            for (step in state.route) {
                                cells.setInt(2, order++)
                                cells.setInt(3, Columns.index(step, width))
                                cells.setNull(4, Types.INTEGER)
                                cells.setNull(5, Types.INTEGER)
                                cells.setNull(6, Types.BOOLEAN)
                                cells.setInt(7, 0)
                                cells.addBatch()
                            }
                            for (visit in state.search) {
                                cells.setInt(2, order++)
                                cells.setInt(3, Columns.index(visit.cell, width))
                                if (visit.previous == null) cells.setNull(4, Types.INTEGER)
                                else cells.setInt(4, Columns.index(visit.previous, width))
                                cells.setInt(5, visit.ticks)
                                cells.setBoolean(6, visit.explored)
                                cells.setInt(7, visit.markedSteps)
                                cells.addBatch()
                            }
                        }
                        navigation.executeBatch()
                        cells.executeBatch()
                    }
            }
    }

    @Throws(SQLException::class)
    fun read(
        db: Connection, width: Int, height: Int, owner: Owner = Owner.COLONIST,
    ): MutableMap<Long, NavigationSnapshot> {
        val states: MutableMap<Long, NavigationSnapshot> = TreeMap<Long, NavigationSnapshot>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT ${owner.id}, goal, step_ticks FROM ${owner.navigation}").use {
                navigation ->
                db.prepareStatement(
                        """
                        SELECT cell_order, cell, previous_cell, travel_ticks, explored, marked_steps
                        FROM ${owner.cells} WHERE ${owner.id} = ? ORDER BY cell_order

                        """
                            .trimIndent()
                    )
                    .use { selectCells ->
                        while (navigation.next()) {
                            val id = navigation.getLong(owner.id)
                            val route: MutableList<Cell> = ArrayList<Cell>()
                            val search: MutableList<Visit> = ArrayList<Visit>()
                            selectCells.setLong(1, id)
                            selectCells.executeQuery().use { cells ->
                                while (cells.next()) {
                                    if (cells.getInt("cell_order") != route.size + search.size) {
                                        throw SaveException("Faltan casillas de navegación")
                                    }
                                    val current =
                                        Columns.requiredCell(cells, "cell", width, height)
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
                                                Columns.cell(
                                                    cells,
                                                    "previous_cell",
                                                    width,
                                                    height,
                                                ),
                                                ticks,
                                                cells.getBoolean("explored"),
                                                cells.getInt("marked_steps"),
                                            )
                                        )
                                }
                            }
                            states.put(
                                id,
                                NavigationSnapshot(
                                    Columns.requiredCell(navigation, "goal", width, height),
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
