package com.colonystories.persistence.h2.colony.trade

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.economy.trade.TradeRelations
import com.colonystories.simulation.economy.trade.TradeRoute
import java.sql.Connection
import java.sql.Statement
import java.util.Map.copyOf as immutableMap

internal object TradeRouteTable {
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_routes (
                post_id BIGINT PRIMARY KEY REFERENCES buildings(id) ON DELETE CASCADE,
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                partner VARCHAR NOT NULL,
                completed_shipments BIGINT NOT NULL CHECK (completed_shipments >= 0)
            )
            """.trimIndent(),
        )
    }

    fun collect(changes: RowChanges, routes: Map<Long, TradeRoute>) {
        val table = changes.table("trade_routes", "post_id", "world_id, partner, completed_shipments")
        for ((postId, route) in routes) table.add(postId, 1, route.partner.name, route.completedShipments)
    }

    fun read(db: Connection): Map<Long, TradeRoute> = db.createStatement().use { sql ->
        sql.executeQuery("SELECT post_id, partner, completed_shipments FROM trade_routes WHERE world_id = 1").use { rows ->
            buildMap {
                while (rows.next()) {
                    val partner = TradePartner.valueOf(rows.getString("partner"))
                    put(rows.getLong("post_id"), TradeRoute(partner, rows.getLong("completed_shipments")))
                }
            }
        }
    }

    fun migrate(relations: TradeRelations, pact: TradePact?): TradeRelations {
        val routes = mutableMapOf<Long, TradeRoute>()
        if (pact != null && pact.removedPost == null) {
            routes[pact.postId] = TradeRoute(pact.partner, if (pact.received) 1 else 0)
        }
        val conflict = relations.conflict
        conflict.raid?.let { raid -> routes.putIfAbsent(raid.postId, TradeRoute(PASO_DEL_JUNCO)) }
        val reliefPost = conflict.reliefPostId
        val updatedConflict = if (reliefPost == null) conflict else {
            val offeredAt = if (routes[reliefPost]?.partner != PASO_DEL_JUNCO) {
                routes.putIfAbsent(reliefPost, TradeRoute(VALLE_DEL_SAUCE))
                reliefPost
            } else {
                routes.entries.firstOrNull { it.value.partner == VALLE_DEL_SAUCE }?.key
            }
            conflict.copy(reliefPostId = offeredAt, valleyOfferedRelief = offeredAt != null && conflict.valleyOfferedRelief)
        }
        return relations.copy(routes = immutableMap(routes), conflict = updatedConflict)
    }
}
