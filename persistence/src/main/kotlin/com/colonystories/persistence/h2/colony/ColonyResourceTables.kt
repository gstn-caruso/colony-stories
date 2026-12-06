package com.colonystories.persistence.h2.colony

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.economy.production.Rock
import com.colonystories.simulation.economy.production.Tree
import com.colonystories.simulation.map.Cell
import java.sql.Connection
import java.sql.Statement

/** Persiste los recursos naturales y los cultivos en sus casillas. */
internal object ColonyResourceTables {
    data class State(
        val trees: Map<Cell, Tree>,
        val bushes: Map<Cell, Bush>,
        val rocks: Map<Cell, Rock>,
        val plots: Map<Cell, FoodPlot>,
    )

    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colony_tiles (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                cell INTEGER PRIMARY KEY, marked BOOLEAN, chopping INTEGER,
                bush_marked BOOLEAN, bush_units INTEGER,
                CHECK ((marked IS NULL) = (chopping IS NULL)),
                CHECK ((bush_marked IS NULL) = (bush_units IS NULL))
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colony_rocks (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                cell INTEGER PRIMARY KEY, marked BOOLEAN NOT NULL, progress INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS food_plots (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                cell INTEGER PRIMARY KEY, kind VARCHAR NOT NULL, growth INTEGER NOT NULL,
                moisture INTEGER NOT NULL, harvest_units INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    fun write(db: Connection, colony: ColonySnapshot, width: Int) {
        db.prepareStatement("INSERT INTO colony_tiles VALUES (1, ?, ?, ?, ?, ?)").use { row ->
            for (cell in (colony.trees.keys + colony.bushes.keys).sorted()) {
                val tree = colony.trees[cell]
                val bush = colony.bushes[cell]
                row.setInt(1, Columns.index(cell, width))
                row.setObject(2, tree?.marked)
                row.setObject(3, tree?.progress)
                row.setObject(4, bush?.marked)
                row.setObject(5, bush?.units)
                row.addBatch()
            }
            row.executeBatch()
        }
        db.prepareStatement("INSERT INTO colony_rocks VALUES (1, ?, ?, ?)").use { row ->
            for ((cell, rock) in colony.rocks) {
                row.setInt(1, Columns.index(cell, width))
                row.setBoolean(2, rock.marked)
                row.setInt(3, rock.progress)
                row.addBatch()
            }
            row.executeBatch()
        }
        db.prepareStatement("INSERT INTO food_plots VALUES (1, ?, ?, ?, ?, ?)").use { row ->
            for ((cell, plot) in colony.foodPlots) {
                row.setInt(1, Columns.index(cell, width))
                row.setString(2, plot.kind.name)
                row.setInt(3, plot.growth)
                row.setInt(4, plot.moisture)
                row.setInt(5, plot.units)
                row.addBatch()
            }
            row.executeBatch()
        }
    }

    fun read(db: Connection, width: Int, height: Int, catalog: ContentCatalog): State {
        val trees = sortedMapOf<Cell, Tree>()
        val bushes = sortedMapOf<Cell, Bush>()
        val rocks = sortedMapOf<Cell, Rock>()
        val plots = sortedMapOf<Cell, FoodPlot>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM colony_tiles").use { rows ->
                while (rows.next()) {
                    val cell = Columns.requiredCell(rows, "cell", width, height)
                    rows.getObject("marked", Boolean::class.javaObjectType)?.let { marked ->
                        trees[cell] = Tree(marked, Columns.requiredInt(rows, "chopping"))
                    }
                    rows.getObject("bush_marked", Boolean::class.javaObjectType)?.let { marked ->
                        bushes[cell] = Bush(marked, Columns.requiredInt(rows, "bush_units"))
                    }
                }
            }
            sql.executeQuery("SELECT * FROM colony_rocks").use { rows ->
                while (rows.next()) {
                    val cell = Columns.requiredCell(rows, "cell", width, height)
                    rocks[cell] = Rock(rows.getBoolean("marked"), rows.getInt("progress"))
                }
            }
            sql.executeQuery("SELECT * FROM food_plots").use { rows ->
                while (rows.next()) {
                    val cell = Columns.requiredCell(rows, "cell", width, height)
                    val kind = FoodPlot.Kind.valueOf(rows.getString("kind"))
                    plots[cell] = FoodPlot(
                        kind,
                        rows.getInt("growth"),
                        rows.getInt("moisture"),
                        rows.getInt("harvest_units"),
                        catalog.crops.getValue(kind),
                    )
                }
            }
        }
        return State(trees, bushes, rocks, plots)
    }
}
