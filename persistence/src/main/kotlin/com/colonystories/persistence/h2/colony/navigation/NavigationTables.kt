package com.colonystories.persistence.h2.colony.navigation

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.navigation.NavigationSnapshot
import com.colonystories.simulation.navigation.NavigationSnapshot.Companion.COLONIST_POINTS_PER_TICK
import com.colonystories.simulation.navigation.NavigationSnapshot.Visit
import com.colonystories.usecases.saves.SaveException
import java.sql.Connection
import java.sql.SQLException
import java.sql.Statement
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
              PRIMARY KEY (${owner.id}, cell),
              CHECK ((travel_ticks IS NULL AND explored IS NULL AND previous_cell IS NULL)
                  OR (travel_ticks >= 0 AND travel_ticks IS NOT NULL AND explored IS NOT NULL)))

            """
                .trimIndent()
        )
    }

    fun addFractionalProgress(sql: Statement) {
        sql.execute(
            "ALTER TABLE colonist_navigation ADD COLUMN IF NOT EXISTS step_subticks INTEGER NOT NULL DEFAULT 0 " +
                "CHECK (step_subticks BETWEEN 0 AND ${COLONIST_POINTS_PER_TICK - 1})"
        )
    }

    fun collect(changes: RowChanges, states: Map<Long, NavigationSnapshot>, width: Int, owner: Owner = Owner.COLONIST) {
        val colonist = owner == Owner.COLONIST
        val navigation = changes.table(owner.navigation, owner.id, if (colonist) "goal, step_ticks, step_subticks" else "goal, step_ticks")
        val cells = changes.table(owner.cells, "${owner.id}, cell", "cell_order, previous_cell, travel_ticks, explored, marked_steps")
        for ((id, state) in states) {
            val goal = Columns.index(state.goal, width)
            if (colonist) navigation.add(id, goal, state.stepProgress / COLONIST_POINTS_PER_TICK, state.stepProgress % COLONIST_POINTS_PER_TICK)
            else navigation.add(id, goal, state.stepProgress)
            state.route.forEachIndexed { order, step ->
                cells.add(id, Columns.index(step, width), order, null, null, null, 0)
            }
            state.search.forEachIndexed { order, visit ->
                cells.add(
                    id, Columns.index(visit.cell, width), order, visit.previous?.let { Columns.index(it, width) },
                    visit.ticks, visit.explored, visit.markedSteps,
                )
            }
        }
    }

    @Throws(SQLException::class)
    fun read(
        db: Connection, width: Int, height: Int, owner: Owner = Owner.COLONIST,
        hasFractionalProgress: Boolean = owner == Owner.COLONIST,
    ): MutableMap<Long, NavigationSnapshot> {
        val states: MutableMap<Long, NavigationSnapshot> = TreeMap<Long, NavigationSnapshot>()
        val pointsPerTick = if (owner == Owner.COLONIST) COLONIST_POINTS_PER_TICK else 1
        val subticks = if (hasFractionalProgress) "step_subticks" else "0"
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT ${owner.id}, goal, step_ticks, $subticks AS subticks FROM ${owner.navigation}").use {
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
                                                if (hasFractionalProgress) ticks else Math.multiplyExact(ticks, pointsPerTick),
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
                                    navigation.getInt("step_ticks") * pointsPerTick + navigation.getInt("subticks"),
                                ),
                            )
                        }
                    }
            }
        }
        return states
    }
}
