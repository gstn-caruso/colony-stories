package com.colonystories.persistence.h2.colony.trade

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.trade.NeighborInventory
import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.economy.trade.TradeRelations
import java.sql.Connection
import java.sql.Statement

internal object TradeRelationsTables {
    private const val LEGACY_EMBARGO_TICKS = 600L

    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_neighbor_inventory (
                world_id INTEGER PRIMARY KEY REFERENCES colony(world_id) ON DELETE CASCADE,
                wood INTEGER NOT NULL CHECK (wood BETWEEN 0 AND ${VALLE_DEL_SAUCE.woodCapacity}),
                rations INTEGER NOT NULL CHECK (rations BETWEEN 0 AND ${TradePartner.RATION_CAPACITY})
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            ALTER TABLE trade_neighbor_inventory ADD COLUMN IF NOT EXISTS junco_wood INTEGER
                DEFAULT ${PASO_DEL_JUNCO.woodCapacity} NOT NULL CHECK (junco_wood BETWEEN 0 AND ${PASO_DEL_JUNCO.woodCapacity})
            """.trimIndent(),
        )
        sql.execute(
            """
            ALTER TABLE trade_neighbor_inventory ADD COLUMN IF NOT EXISTS junco_rations INTEGER
                DEFAULT 0 NOT NULL CHECK (junco_rations BETWEEN 0 AND ${TradePartner.RATION_CAPACITY})
            """.trimIndent(),
        )
        sql.execute("ALTER TABLE trade_neighbor_inventory ADD COLUMN IF NOT EXISTS valley_dispatched BOOLEAN DEFAULT FALSE NOT NULL")
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_embargo (
                world_id INTEGER PRIMARY KEY REFERENCES colony(world_id) ON DELETE CASCADE,
                started_tick BIGINT NOT NULL,
                outcome_tick BIGINT,
                outcome_kind VARCHAR,
                building_kind VARCHAR,
                reopened BOOLEAN NOT NULL,
                CHECK ((outcome_tick IS NULL) = (outcome_kind IS NULL))
            )
            """.trimIndent(),
        )
        sql.execute(
            "ALTER TABLE trade_embargo ADD COLUMN IF NOT EXISTS reopens_tick BIGINT " +
                "CONSTRAINT trade_embargo_deadline CHECK (reopens_tick > started_tick)",
        )
    }

    fun addConflictColumns(sql: Statement) {
        sql.execute("ALTER TABLE trade_embargo ADD COLUMN IF NOT EXISTS early_reopened_tick BIGINT")
    }

    fun collect(changes: RowChanges, relations: TradeRelations) {
        val valley = relations.valleyInventory
        val junco = relations.juncoInventory
        changes.table("trade_neighbor_inventory", "world_id", "wood, rations, junco_wood, junco_rations, valley_dispatched")
            .add(1, valley.wood, valley.rations, junco.wood, junco.rations, relations.valleyDispatched)
        val embargo = changes.table(
            "trade_embargo", "world_id",
            "started_tick, reopens_tick, outcome_tick, outcome_kind, building_kind, reopened, early_reopened_tick",
        )
        relations.embargo?.let {
            embargo.add(
                1, it.startedAt, it.reopensAt, it.outcome?.tick, it.outcome?.response?.name, it.outcome?.building?.name,
                it.reopened, it.earlyReopenedAt,
            )
        }
    }

    fun readLegacyInventory(db: Connection): NeighborInventory = db.createStatement().use { sql ->
        sql.executeQuery("SELECT wood, rations FROM trade_neighbor_inventory WHERE world_id = 1").use { row ->
            require(row.next()) { "Faltan las existencias de Valle del Sauce" }
            NeighborInventory(row.getInt("wood"), row.getInt("rations"))
        }
    }

    fun read(db: Connection, hasEmbargoDeadline: Boolean, hasTradeConflict: Boolean): TradeRelations = db.createStatement().use { sql ->
        val embargo = sql.executeQuery("SELECT * FROM trade_embargo WHERE world_id = 1").use { row ->
            if (!row.next()) null else {
                val outcome = row.getString("outcome_kind")?.let { kind ->
                    TradeEmbargo.Outcome(
                        row.getLong("outcome_tick"),
                        TradeEmbargo.Response.valueOf(kind),
                        row.getString("building_kind")?.let(BuildingType::valueOf),
                    )
                }
                val startedAt = row.getLong("started_tick")
                val reopensAt = if (hasEmbargoDeadline) row.getLong("reopens_tick")
                    else Math.addExact(startedAt, LEGACY_EMBARGO_TICKS)
                val earlyReopening = if (hasTradeConflict) row.getLong("early_reopened_tick").takeUnless { row.wasNull() } else null
                TradeEmbargo(startedAt, reopensAt, outcome, row.getBoolean("reopened"), earlyReopening)
            }
        }
        sql.executeQuery("SELECT * FROM trade_neighbor_inventory WHERE world_id = 1").use { row ->
            require(row.next()) { "Faltan las existencias comerciales" }
            TradeRelations(
                valleyInventory = NeighborInventory(row.getInt("wood"), row.getInt("rations")),
                juncoInventory = NeighborInventory(row.getInt("junco_wood"), row.getInt("junco_rations")),
                valleyDispatched = row.getBoolean("valley_dispatched"),
                embargo = embargo,
            )
        }
    }
}
