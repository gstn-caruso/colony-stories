package com.colonystories.persistence.h2.colony.trade

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.trade.TradePact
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
                received BOOLEAN NOT NULL,
                reserve_rations INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    fun collect(changes: RowChanges, trade: TradePact?) {
        val pact = changes.table("trade_pact", "world_id", "post_id, staged_rations, arrival_tick, received, reserve_rations")
        trade?.let { pact.add(1, it.postId, it.stagedRations, it.arrivalTick, it.received, it.reserve) }
    }

    fun read(db: Connection, stacks: Map<String, ItemStack>): TradePact? =
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM trade_pact").use { row ->
                if (!row.next()) return null
                val trade = TradePact(
                    row.getLong("post_id"),
                    row.getInt("staged_rations"),
                    row.getLong("arrival_tick").takeUnless { row.wasNull() },
                    row.getBoolean("received"),
                    row.getInt("reserve_rations"),
                )
                val staged = stacks["STAGED"]
                val incoming = stacks["INCOMING"]
                require(
                    if (trade.hasStagedStack()) staged?.resource == Resource.FOOD && staged.units == trade.stagedRations
                    else staged == null
                ) { "Raciones comerciales inválidas" }
                require(
                    if (trade.hasIncomingStack()) incoming?.resource == Resource.WOOD &&
                        incoming.units == TradePact.WOOD && incoming.importedWood == TradePact.WOOD
                    else incoming == null
                ) { "Carga comercial inválida" }
                trade.copy(stagedId = staged?.id ?: 0, incomingId = incoming?.id ?: 0)
            }
        }
}
