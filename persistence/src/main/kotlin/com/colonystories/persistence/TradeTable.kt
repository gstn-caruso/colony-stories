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
        sql.execute("ALTER TABLE trade_pact ADD COLUMN IF NOT EXISTS reserve_rations INTEGER DEFAULT 0 NOT NULL")
    }

    fun write(db: Connection, trade: TradePact?) {
        if (trade == null) return
        db.prepareStatement(
            "INSERT INTO trade_pact (world_id, post_id, staged_rations, arrival_tick, received, reserve_rations) " +
                "VALUES (1, ?, ?, ?, ?, ?)"
        ).use { row ->
            row.setLong(1, trade.postId)
            row.setInt(2, trade.stagedRations)
            row.setObject(3, trade.arrivalTick)
            row.setBoolean(4, trade.received)
            row.setInt(5, trade.reserve)
            row.executeUpdate()
        }
    }

    fun read(db: Connection, schema: Int): TradePact? =
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM trade_pact").use { row ->
                if (!row.next()) return null
                TradePact(
                    row.getLong("post_id"),
                    row.getInt("staged_rations"),
                    row.getLong("arrival_tick").takeUnless { row.wasNull() },
                    row.getBoolean("received"),
                    if (schema < 21) 0 else row.getInt("reserve_rations"),
                )
            }
        }
}
