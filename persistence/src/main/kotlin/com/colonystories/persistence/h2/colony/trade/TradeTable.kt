package com.colonystories.persistence.h2.colony.trade

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradeTerms
import java.sql.Connection
import java.sql.Statement

internal object TradeTable {
    private val legacyTerms = TradeTerms(6, 8, 120)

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

    fun upgrade(sql: Statement) {
        sql.execute("ALTER TABLE trade_pact ADD COLUMN IF NOT EXISTS partner VARCHAR DEFAULT 'VALLE_DEL_SAUCE' NOT NULL")
        sql.execute("ALTER TABLE trade_pact ADD COLUMN IF NOT EXISTS agreed_rations INTEGER DEFAULT ${legacyTerms.rations} NOT NULL")
        sql.execute("ALTER TABLE trade_pact ADD COLUMN IF NOT EXISTS agreed_wood INTEGER DEFAULT ${legacyTerms.wood} NOT NULL")
        sql.execute("ALTER TABLE trade_pact ADD COLUMN IF NOT EXISTS travel_ticks BIGINT DEFAULT ${legacyTerms.travelTicks} NOT NULL")
    }

    fun addConflictColumns(sql: Statement) {
        sql.execute("ALTER TABLE trade_pact ADD COLUMN IF NOT EXISTS embargo_relief BOOLEAN DEFAULT FALSE NOT NULL")
        sql.execute("ALTER TABLE trade_pact ADD COLUMN IF NOT EXISTS removed_post_cell INTEGER")
    }

    fun createLoadingCrew(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_loaders (
                world_id INTEGER NOT NULL REFERENCES trade_pact(world_id) ON DELETE CASCADE,
                colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
                PRIMARY KEY (world_id, colonist_id)
            )
            """.trimIndent(),
        )
    }

    fun collect(changes: RowChanges, trade: TradePact?, width: Int) {
        val pact = changes.table(
            "trade_pact", "world_id", "post_id, staged_rations, arrival_tick, received, reserve_rations, " +
                "partner, agreed_rations, agreed_wood, travel_ticks, embargo_relief, removed_post_cell",
        )
        val loaders = changes.table("trade_loaders", "world_id, colonist_id", "")
        trade?.let {
            pact.add(
                1, it.postId, it.stagedRations, it.arrivalTick, it.received, it.reserve,
                it.partner.name, it.terms.rations, it.terms.wood, it.terms.travelTicks,
                it.embargoRelief, it.removedPost?.let { cell -> Columns.index(cell, width) },
            )
            for (workerId in it.loadingCrew.sorted()) loaders.add(1, workerId)
        }
    }

    fun read(
        db: Connection,
        stacks: Map<String, ItemStack>,
        hasPartners: Boolean,
        hasTradeConflict: Boolean,
        hasLoadingCrew: Boolean,
        width: Int,
        height: Int,
    ): TradePact? =
        db.createStatement().use { sql ->
            val crew = if (hasLoadingCrew) {
                sql.executeQuery("SELECT colonist_id FROM trade_loaders").use { rows ->
                    buildSet { while (rows.next()) add(rows.getLong("colonist_id")) }
                }
            } else emptySet()
            sql.executeQuery("SELECT * FROM trade_pact").use { row ->
                if (!row.next()) return null
                val partner = if (hasPartners) TradePartner.valueOf(row.getString("partner"))
                    else TradePartner.VALLE_DEL_SAUCE
                val terms = if (hasPartners) TradeTerms(
                    row.getInt("agreed_rations"), row.getInt("agreed_wood"), row.getLong("travel_ticks"),
                ) else legacyTerms
                val trade = TradePact(
                    row.getLong("post_id"),
                    row.getInt("staged_rations"),
                    row.getLong("arrival_tick").takeUnless { row.wasNull() },
                    row.getBoolean("received"),
                    row.getInt("reserve_rations"),
                    partner = partner,
                    terms = terms,
                    embargoRelief = hasTradeConflict && row.getBoolean("embargo_relief"),
                    removedPost = if (hasTradeConflict) Columns.cell(row, "removed_post_cell", width, height) else null,
                    loadingCrew = crew,
                )
                val staged = stacks["STAGED"]
                val incoming = stacks["INCOMING"]
                require(
                    if (trade.hasStagedStack()) staged?.resource == Resource.FOOD && staged.units == trade.stagedRations
                    else staged == null
                ) { "Raciones comerciales inválidas" }
                require(
                    if (trade.hasIncomingStack()) incoming?.resource == Resource.WOOD &&
                        incoming.units == terms.wood && incoming.importedWood == terms.wood
                    else incoming == null
                ) { "Carga comercial inválida" }
                trade.copy(stagedId = staged?.id ?: 0, incomingId = incoming?.id ?: 0)
            }
        }
}
