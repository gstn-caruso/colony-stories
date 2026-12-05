package com.colonystories.persistence

import com.colonystories.simulation.TradePact
import java.sql.Connection
import java.sql.Statement

internal object TradeTable {
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_pact (
                world_id INTEGER PRIMARY KEY REFERENCES colony(world_id) ON DELETE CASCADE,
                post_id BIGINT NOT NULL,
                staged_rations INTEGER NOT NULL,
                arrival_tick BIGINT,
                received BOOLEAN NOT NULL
            )
            """.trimIndent(),
        )
    }

    fun write(db: Connection, trade: TradePact?) {
        if (trade == null) return
        db.prepareStatement("INSERT INTO trade_pact VALUES (1, ?, ?, ?, ?)").use { row ->
            row.setLong(1, trade.postId)
            row.setInt(2, trade.stagedRations)
            row.setObject(3, trade.arrivalTick)
            row.setBoolean(4, trade.received)
            row.executeUpdate()
        }
    }

    fun read(db: Connection): TradePact? =
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT post_id, staged_rations, arrival_tick, received FROM trade_pact").use { row ->
                if (!row.next()) return null
                TradePact(
                    row.getLong("post_id"),
                    row.getInt("staged_rations"),
                    row.getLong("arrival_tick").takeUnless { row.wasNull() },
                    row.getBoolean("received"),
                )
            }
        }
}
