package com.colonystories.persistence.h2.colony.trade

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.economy.trade.TradePolitics.Ballot
import com.colonystories.simulation.economy.trade.TradePolitics.Departure
import com.colonystories.simulation.economy.trade.TradePolitics.Reaction
import com.colonystories.simulation.economy.trade.TradePolitics.Vote
import java.sql.Connection
import java.sql.Statement

internal object TradePoliticsTables {
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_departure (
                world_id INTEGER PRIMARY KEY REFERENCES colony(world_id) ON DELETE CASCADE,
                tick BIGINT NOT NULL CHECK (tick > 0),
                post_cell INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_votes (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                vote_order INTEGER PRIMARY KEY,
                tick BIGINT NOT NULL,
                reserve_rations INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_ballots (
                vote_order INTEGER NOT NULL REFERENCES trade_votes(vote_order) ON DELETE CASCADE,
                colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
                food_concern INTEGER NOT NULL,
                building_interest BOOLEAN NOT NULL,
                reaction_memory VARCHAR,
                PRIMARY KEY (vote_order, colonist_id)
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS trade_reactions (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                reaction_order INTEGER PRIMARY KEY,
                tick BIGINT NOT NULL,
                colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
                kind VARCHAR NOT NULL,
                building_kind VARCHAR
            )
            """.trimIndent(),
        )
    }

    fun upgrade(sql: Statement) {
        sql.execute("ALTER TABLE trade_votes ADD COLUMN IF NOT EXISTS partner VARCHAR DEFAULT 'VALLE_DEL_SAUCE' NOT NULL")
        sql.execute("ALTER TABLE trade_ballots ADD COLUMN IF NOT EXISTS fears_embargo BOOLEAN DEFAULT FALSE NOT NULL")
    }

    fun collect(changes: RowChanges, politics: TradePolitics, width: Int) {
        val departure = changes.table("trade_departure", "world_id", "tick, post_cell")
        politics.lastDeparture?.let { departure.add(1, it.tick, Columns.index(it.post, width)) }
        val votes = changes.table("trade_votes", "vote_order", "world_id, tick, reserve_rations, partner")
        val ballots = changes.table(
            "trade_ballots", "vote_order, colonist_id", "food_concern, building_interest, reaction_memory, fears_embargo",
        )
        politics.votes.forEachIndexed { order, vote ->
            votes.add(order, 1, vote.tick, vote.reserve, vote.partner.name)
            for (ballot in vote.ballots) {
                ballots.add(
                    order, ballot.colonistId, ballot.foodConcern, ballot.buildingInterest, ballot.memory?.name, ballot.fearsEmbargo,
                )
            }
        }
        val reactions = changes.table("trade_reactions", "reaction_order", "world_id, tick, colonist_id, kind, building_kind")
        politics.reactions.forEachIndexed { order, reaction ->
            reactions.add(order, 1, reaction.tick, reaction.colonistId, reaction.kind.name, reaction.building?.name)
        }
    }

    fun read(db: Connection, width: Int, height: Int, hasPartners: Boolean): TradePolitics = db.createStatement().use { sql ->
        val departure = sql.executeQuery("SELECT tick, post_cell FROM trade_departure").use { row ->
            if (!row.next()) null else Departure(row.getLong("tick"), Columns.requiredCell(row, "post_cell", width, height))
        }
        val ballots = mutableMapOf<Int, MutableList<Ballot>>()
        sql.executeQuery("SELECT * FROM trade_ballots ORDER BY vote_order, colonist_id").use { rows ->
            while (rows.next()) {
                ballots.getOrPut(rows.getInt("vote_order")) { mutableListOf() }.add(
                    Ballot(
                        rows.getLong("colonist_id"),
                        rows.getInt("food_concern"),
                        rows.getBoolean("building_interest"),
                        rows.getString("reaction_memory")?.let(Reaction.Kind::valueOf),
                        hasPartners && rows.getBoolean("fears_embargo"),
                    )
                )
            }
        }
        val votes = sql.executeQuery("SELECT * FROM trade_votes ORDER BY vote_order").use { rows ->
            buildList {
                while (rows.next()) {
                    val order = rows.getInt("vote_order")
                    require(order == size) { "Orden de la asamblea inválido" }
                    val partner = if (hasPartners) TradePartner.valueOf(rows.getString("partner"))
                        else TradePartner.VALLE_DEL_SAUCE
                    add(Vote(rows.getLong("tick"), rows.getInt("reserve_rations"), ballots.getValue(order), partner))
                }
            }
        }
        val reactions = sql.executeQuery("SELECT * FROM trade_reactions ORDER BY reaction_order").use { rows ->
            buildList {
                while (rows.next()) {
                    require(rows.getInt("reaction_order") == size) { "Orden de reacciones inválido" }
                    add(
                        Reaction(
                            rows.getLong("tick"),
                            rows.getLong("colonist_id"),
                            Reaction.Kind.valueOf(rows.getString("kind")),
                            rows.getString("building_kind")?.let(BuildingType::valueOf),
                        )
                    )
                }
            }
        }
        TradePolitics(votes, reactions, departure)
    }
}
