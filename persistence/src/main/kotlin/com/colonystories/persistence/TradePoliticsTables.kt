package com.colonystories.persistence

import com.colonystories.simulation.BuildingType
import com.colonystories.simulation.TradePolitics
import com.colonystories.simulation.TradePolitics.Ballot
import com.colonystories.simulation.TradePolitics.Departure
import com.colonystories.simulation.TradePolitics.Reaction
import com.colonystories.simulation.TradePolitics.Vote
import java.sql.Connection
import java.sql.Statement

internal object TradePoliticsTables {
    fun create(sql: Statement) {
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
        sql.execute("ALTER TABLE colony ADD COLUMN IF NOT EXISTS last_trade_departure BIGINT")
        sql.execute("ALTER TABLE colony ADD COLUMN IF NOT EXISTS last_trade_post INTEGER")
    }

    fun write(db: Connection, politics: TradePolitics, width: Int) {
        politics.lastDeparture?.let { departure ->
            db.prepareStatement("UPDATE colony SET last_trade_departure = ?, last_trade_post = ?").use { row ->
                row.setLong(1, departure.tick)
                row.setInt(2, ColonyTables.index(departure.post, width))
                row.executeUpdate()
            }
        }
        if (politics.votes.isNotEmpty()) {
            db.prepareStatement("INSERT INTO trade_votes VALUES (1, ?, ?, ?)").use { row ->
                politics.votes.forEachIndexed { index, vote ->
                    row.setInt(1, index)
                    row.setLong(2, vote.tick)
                    row.setInt(3, vote.reserve)
                    row.addBatch()
                }
                row.executeBatch()
            }
            db.prepareStatement("INSERT INTO trade_ballots VALUES (?, ?, ?, ?, ?)").use { row ->
                politics.votes.forEachIndexed { index, vote ->
                    for (ballot in vote.ballots) {
                        row.setInt(1, index)
                        row.setLong(2, ballot.colonistId)
                        row.setInt(3, ballot.foodConcern)
                        row.setBoolean(4, ballot.buildingInterest)
                        row.setString(5, ballot.memory?.name)
                        row.addBatch()
                    }
                }
                row.executeBatch()
            }
        }
        if (politics.reactions.isEmpty()) return
        db.prepareStatement("INSERT INTO trade_reactions VALUES (1, ?, ?, ?, ?, ?)").use { row ->
            politics.reactions.forEachIndexed { index, reaction ->
                row.setInt(1, index)
                row.setLong(2, reaction.tick)
                row.setLong(3, reaction.colonistId)
                row.setString(4, reaction.kind.name)
                row.setString(5, reaction.building?.name)
                row.addBatch()
            }
            row.executeBatch()
        }
    }

    fun read(db: Connection, width: Int, height: Int): TradePolitics = db.createStatement().use { sql ->
        val departure = sql.executeQuery("SELECT last_trade_departure, last_trade_post FROM colony").use { row ->
            check(row.next())
            val tick = row.getLong("last_trade_departure")
            if (row.wasNull()) null else Departure(tick, ColonyTables.requiredCell(row, "last_trade_post", width, height))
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
                    )
                )
            }
        }
        val votes = sql.executeQuery("SELECT * FROM trade_votes ORDER BY vote_order").use { rows ->
            buildList {
                while (rows.next()) {
                    val order = rows.getInt("vote_order")
                    require(order == size) { "Orden de la asamblea inválido" }
                    add(Vote(rows.getLong("tick"), rows.getInt("reserve_rations"), ballots.getValue(order)))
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
