package com.colonystories.persistence.h2.colony.animals

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.persistence.h2.colony.navigation.NavigationTables
import com.colonystories.simulation.animals.HenSnapshot
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.map.Cell
import java.sql.Connection
import java.sql.Statement

internal object HenTables {
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS hens (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              id BIGINT PRIMARY KEY, home_id BIGINT, position_cell INTEGER NOT NULL,
              hunger INTEGER NOT NULL, fatigue INTEGER NOT NULL, instinct VARCHAR NOT NULL,
              reason VARCHAR NOT NULL, destination_cell INTEGER, retry_ticks INTEGER NOT NULL,
              eaten_today INTEGER NOT NULL, laying_progress INTEGER NOT NULL)
            """.trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS forage_consumption (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              cell INTEGER PRIMARY KEY, portions INTEGER NOT NULL CHECK (portions BETWEEN 1 AND 3))
            """.trimIndent()
        )
        NavigationTables.create(sql, NavigationTables.Owner.HEN)
    }

    fun write(db: Connection, colony: ColonySnapshot, width: Int) {
        db.prepareStatement(
            """
            INSERT INTO hens (
              world_id, id, home_id, position_cell, hunger, fatigue, instinct, reason,
              destination_cell, retry_ticks, eaten_today, laying_progress)
            VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { row ->
            for (hen in colony.hens) {
                row.setLong(1, hen.id)
                row.setObject(2, hen.homeId)
                row.setInt(3, Columns.index(hen.position, width))
                row.setInt(4, hen.hunger)
                row.setInt(5, hen.fatigue)
                row.setString(6, hen.instinct.name)
                row.setString(7, hen.reason.name)
                row.setObject(8, hen.destination?.let { Columns.index(it, width) })
                row.setInt(9, hen.retryTicks)
                row.setInt(10, hen.eatenToday)
                row.setInt(11, hen.layingProgress)
                row.addBatch()
            }
            row.executeBatch()
        }
        db.prepareStatement(
            "INSERT INTO forage_consumption (world_id, cell, portions) VALUES (1, ?, ?)"
        ).use { row ->
            for ((cell, portions) in colony.forageConsumed) {
                row.setInt(1, Columns.index(cell, width))
                row.setInt(2, portions)
                row.addBatch()
            }
            row.executeBatch()
        }
        val navigation = colony.hens.mapNotNull { hen -> hen.navigation?.let { hen.id to it } }.toMap()
        NavigationTables.write(db, navigation, width, NavigationTables.Owner.HEN)
    }

    fun readHens(db: Connection, width: Int, height: Int): List<HenSnapshot> {
        val navigation = NavigationTables.read(db, width, height, NavigationTables.Owner.HEN)
        return db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM hens ORDER BY id").use { rows ->
                buildList {
                    while (rows.next()) {
                        val id = rows.getLong("id")
                        add(
                            HenSnapshot(
                                id = id,
                                position = Columns.requiredCell(rows, "position_cell", width, height),
                                homeId = rows.getObject("home_id", Long::class.javaObjectType),
                                hunger = rows.getInt("hunger"),
                                fatigue = rows.getInt("fatigue"),
                                instinct = HenSnapshot.Instinct.valueOf(rows.getString("instinct")),
                                reason = HenSnapshot.Reason.valueOf(rows.getString("reason")),
                                destination = Columns.cell(rows, "destination_cell", width, height),
                                retryTicks = rows.getInt("retry_ticks"),
                                eatenToday = rows.getInt("eaten_today"),
                                layingProgress = rows.getInt("laying_progress"),
                                navigation = navigation[id],
                            )
                        )
                    }
                }
            }
        }
    }

    fun readForage(db: Connection, width: Int, height: Int): Map<Cell, Int> =
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT cell, portions FROM forage_consumption").use { rows ->
                buildMap {
                    while (rows.next()) {
                        put(Columns.requiredCell(rows, "cell", width, height), rows.getInt("portions"))
                    }
                }
            }
        }
}
