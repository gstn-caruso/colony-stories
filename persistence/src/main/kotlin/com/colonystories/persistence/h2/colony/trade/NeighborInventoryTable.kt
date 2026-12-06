package com.colonystories.persistence.h2.colony.trade

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.economy.trade.NeighborInventory
import java.sql.Connection

internal object NeighborInventoryTable {
    fun create(db: Connection) {
        db.createStatement().use { sql ->
            sql.execute(
                """
                CREATE TABLE IF NOT EXISTS trade_neighbor_inventory (
                    world_id INTEGER PRIMARY KEY REFERENCES colony(world_id) ON DELETE CASCADE,
                    wood INTEGER NOT NULL CHECK (wood BETWEEN 0 AND ${NeighborInventory.WOOD_CAPACITY}),
                    rations INTEGER NOT NULL CHECK (rations BETWEEN 0 AND ${NeighborInventory.RATION_CAPACITY})
                )
                """.trimIndent(),
            )
        }
    }

    fun collect(changes: RowChanges, inventory: NeighborInventory) {
        changes.table("trade_neighbor_inventory", "world_id", "wood, rations")
            .add(1, inventory.wood, inventory.rations)
    }

    fun read(db: Connection): NeighborInventory = db.createStatement().use { sql ->
        sql.executeQuery("SELECT wood, rations FROM trade_neighbor_inventory WHERE world_id = 1").use { row ->
            require(row.next()) { "Faltan las existencias de Valle del Sauce" }
            NeighborInventory(row.getInt("wood"), row.getInt("rations"))
        }
    }
}
