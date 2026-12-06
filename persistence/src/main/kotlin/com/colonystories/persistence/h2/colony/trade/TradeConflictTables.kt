package com.colonystories.persistence.h2.colony.trade

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeConflict.Event
import com.colonystories.simulation.economy.trade.TradeConflict.Raid
import com.colonystories.simulation.economy.trade.TradeConflict.Soldier
import com.colonystories.simulation.map.Cell
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Statement

internal object TradeConflictTables {
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_conflict (
                world_id INTEGER PRIMARY KEY REFERENCES colony(world_id) ON DELETE CASCADE,
                tension VARCHAR NOT NULL, cools_tick BIGINT, suspended_until BIGINT,
                relief_post BIGINT, valley_offered_relief BOOLEAN NOT NULL,
                raid_post BIGINT, mobilized_tick BIGINT, enters_tick BIGINT, entered_tick BIGINT, raid_ends_tick BIGINT,
                CHECK ((raid_post IS NULL) = (mobilized_tick IS NULL)),
                CHECK ((raid_post IS NULL) = (enters_tick IS NULL)),
                CHECK (entered_tick IS NULL OR raid_post IS NOT NULL),
                CHECK ((entered_tick IS NULL) = (raid_ends_tick IS NULL))
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS raid_soldiers (
                id BIGINT PRIMARY KEY, world_id INTEGER NOT NULL REFERENCES trade_conflict(world_id) ON DELETE CASCADE,
                position_cell INTEGER NOT NULL, route_known BOOLEAN NOT NULL, next_strike_tick BIGINT
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS raid_route (
                soldier_id BIGINT NOT NULL REFERENCES raid_soldiers(id) ON DELETE CASCADE,
                step_order INTEGER NOT NULL, cell INTEGER NOT NULL, PRIMARY KEY (soldier_id, step_order)
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_conflict_history (
                world_id INTEGER NOT NULL REFERENCES trade_conflict(world_id) ON DELETE CASCADE,
                event_order INTEGER NOT NULL, event_tick BIGINT NOT NULL, kind VARCHAR NOT NULL,
                PRIMARY KEY (world_id, event_order)
            )
            """.trimIndent(),
        )
    }

    fun collect(changes: RowChanges, conflict: TradeConflict, width: Int) {
        val state = changes.table(
            "trade_conflict", "world_id",
            "tension, cools_tick, suspended_until, relief_post, valley_offered_relief, " +
                "raid_post, mobilized_tick, enters_tick, entered_tick, raid_ends_tick",
        )
        val soldiers = changes.table("raid_soldiers", "id", "world_id, position_cell, route_known, next_strike_tick")
        val route = changes.table("raid_route", "soldier_id, step_order", "cell")
        val history = changes.table("trade_conflict_history", "world_id, event_order", "event_tick, kind")
        val raid = conflict.raid
        state.add(
            1, conflict.tension.name, conflict.coolsAt, conflict.juncoSuspendedUntil,
            conflict.reliefPostId, conflict.valleyOfferedRelief,
            raid?.postId, raid?.mobilizedAt, raid?.entersAt, raid?.enteredAt, raid?.endsAt,
        )
        for (soldier in raid?.soldiers.orEmpty()) {
            soldiers.add(soldier.id, 1, Columns.index(soldier.position, width), soldier.route != null, soldier.nextStrikeAt)
            soldier.route?.forEachIndexed { order, cell -> route.add(soldier.id, order, Columns.index(cell, width)) }
        }
        conflict.history.forEachIndexed { order, event -> history.add(1, order, event.tick, event.kind.name) }
    }

    fun read(db: Connection, width: Int, height: Int): TradeConflict = db.createStatement().use { sql ->
        val paths = mutableMapOf<Long, MutableList<Cell>>()
        sql.executeQuery("SELECT * FROM raid_route ORDER BY soldier_id, step_order").use { rows ->
            while (rows.next()) {
                val path = paths.getOrPut(rows.getLong("soldier_id")) { mutableListOf() }
                require(rows.getInt("step_order") == path.size) { "Faltan pasos de la incursión" }
                path.add(Columns.requiredCell(rows, "cell", width, height))
            }
        }
        val soldiers = sql.executeQuery("SELECT * FROM raid_soldiers ORDER BY id").use { rows ->
            buildList {
                while (rows.next()) {
                    val id = rows.getLong("id")
                    val path = paths[id]
                    val known = rows.getBoolean("route_known")
                    require(known || path == null) { "Ruta de soldado inesperada" }
                    add(Soldier(
                        id, Columns.requiredCell(rows, "position_cell", width, height),
                        if (known) path.orEmpty().toList() else null, rows.optionalLong("next_strike_tick"),
                    ))
                }
            }
        }
        val history = sql.executeQuery("SELECT * FROM trade_conflict_history ORDER BY event_order").use { rows ->
            buildList {
                while (rows.next()) {
                    require(rows.getInt("event_order") == size) { "Faltan hechos del conflicto" }
                    add(Event(rows.getLong("event_tick"), Event.Kind.valueOf(rows.getString("kind"))))
                }
            }
        }
        sql.executeQuery("SELECT * FROM trade_conflict WHERE world_id = 1").use { row ->
            require(row.next()) { "Falta el estado del conflicto comercial" }
            val target = row.optionalLong("raid_post")
            require(target != null || soldiers.isEmpty()) { "Soldados sin incursión" }
            TradeConflict(
                tension = TradeConflict.Tension.valueOf(row.getString("tension")),
                coolsAt = row.optionalLong("cools_tick"),
                juncoSuspendedUntil = row.optionalLong("suspended_until"),
                reliefPostId = row.optionalLong("relief_post"),
                valleyOfferedRelief = row.getBoolean("valley_offered_relief"),
                raid = target?.let {
                    Raid(
                        it, row.getLong("mobilized_tick"), row.getLong("enters_tick"),
                        row.optionalLong("entered_tick"), row.optionalLong("raid_ends_tick"), soldiers,
                    )
                },
                history = history,
            )
        }
    }

    private fun ResultSet.optionalLong(column: String): Long? = getLong(column).takeUnless { wasNull() }
}
