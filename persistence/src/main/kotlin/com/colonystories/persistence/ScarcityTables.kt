package com.colonystories.persistence

import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.RationDecision
import com.colonystories.simulation.ScarcityMemory
import java.sql.Connection
import java.sql.SQLException
import java.sql.Statement

internal object ScarcityTables {
    @Throws(SQLException::class)
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS hunger_memories (
              colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              episode_tick BIGINT NOT NULL, PRIMARY KEY (colonist_id, episode_tick))

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS ration_shares_received (
              colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              giver_id BIGINT NOT NULL, shares INTEGER NOT NULL CHECK (shares > 0),
              PRIMARY KEY (colonist_id, giver_id))

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS ration_decisions (
              colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
              decision_tick BIGINT NOT NULL, other_id BIGINT NOT NULL, ration_cell INTEGER NOT NULL,
              status_name VARCHAR NOT NULL, predisposition INTEGER NOT NULL, sharing_bonus INTEGER NOT NULL,
              reciprocity_bonus INTEGER NOT NULL, other_hungrier BOOLEAN NOT NULL, hunger_penalty INTEGER NOT NULL,
              urgent BOOLEAN NOT NULL)

            """
                .trimIndent()
        )
        sql.execute("ALTER TABLE ration_decisions ADD COLUMN IF NOT EXISTS generosity INTEGER")
    }

    @Throws(SQLException::class)
    fun write(db: Connection, people: List<Colonist>, width: Int) {
        db.prepareStatement(
                """
                INSERT INTO hunger_memories(colonist_id, episode_tick) VALUES (?,?)

                """
                    .trimIndent()
            )
            .use { hunger ->
                db.prepareStatement(
                        """
                        INSERT INTO ration_shares_received(colonist_id, giver_id, shares) VALUES (?,?,?)

                        """
                            .trimIndent()
                    )
                    .use { shares ->
                        db.prepareStatement(
                                """
                                INSERT INTO ration_decisions(colonist_id, decision_tick, other_id, ration_cell, status_name,
                                    predisposition, sharing_bonus, reciprocity_bonus, other_hungrier, hunger_penalty, urgent, generosity)
                                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)

                                """
                                    .trimIndent()
                            )
                            .use { decisions ->
                                for (person in people) {
                                    for (tick in person.scarcity.maximumHungerTicks) {
                                        hunger.setLong(1, person.id)
                                        hunger.setLong(2, tick)
                                        hunger.addBatch()
                                    }
                                    for (share in person.scarcity.sharesReceived.entries) {
                                        shares.setLong(1, person.id)
                                        shares.setLong(2, share.key)
                                        shares.setInt(3, share.value)
                                        shares.addBatch()
                                    }
                                    val decision = person.scarcity.lastDecision
                                    if (decision == null) continue
                                    decisions.setLong(1, person.id)
                                    decisions.setLong(2, decision.tick)
                                    decisions.setLong(3, decision.otherId)
                                    decisions.setInt(4, ColonyTables.index(decision.ration, width))
                                    decisions.setString(5, decision.status.name)
                                    decisions.setInt(6, decision.predisposition)
                                    decisions.setInt(7, decision.sharingBonus)
                                    decisions.setInt(8, decision.reciprocityBonus)
                                    decisions.setBoolean(9, decision.otherHungrier)
                                    decisions.setInt(10, decision.hungerPenalty)
                                    decisions.setBoolean(11, decision.urgent)
                                    decisions.setInt(12, decision.generosity)
                                    decisions.addBatch()
                                }
                                hunger.executeBatch()
                                shares.executeBatch()
                                decisions.executeBatch()
                            }
                    }
            }
    }

    @Throws(SQLException::class)
    fun read(db: Connection, width: Int, height: Int, schema: Int): Histories {
        val hunger = HashMap<Long, MutableList<Long>>()
        val shares = HashMap<Long, MutableMap<Long, Int>>()
        val decisions = HashMap<Long, RationDecision>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM hunger_memories ORDER BY episode_tick").use { rows ->
                while (rows.next()) {
                    hunger
                        .computeIfAbsent(rows.getLong("colonist_id")) { id: kotlin.Long? ->
                            java.util.ArrayList<kotlin.Long>()
                        }
                        .add(rows.getLong("episode_tick"))
                }
            }
            sql.executeQuery("SELECT * FROM ration_shares_received").use { rows ->
                while (rows.next()) {
                    shares
                        .computeIfAbsent(rows.getLong("colonist_id")) { id: kotlin.Long? ->
                            java.util.HashMap<kotlin.Long, kotlin.Int>()
                        }
                        .put(rows.getLong("giver_id"), rows.getInt("shares"))
                }
            }
            sql.executeQuery("SELECT * FROM ration_decisions").use { rows ->
                while (rows.next()) {
                    val predisposition = rows.getInt("predisposition")
                    val generosity =
                        if (schema < 9) predisposition
                        else ColonyTables.requiredInt(rows, "generosity")
                    decisions.put(
                        rows.getLong("colonist_id"),
                        RationDecision(
                            rows.getLong("decision_tick"),
                            rows.getLong("other_id"),
                            ColonyTables.requiredCell(rows, "ration_cell", width, height),
                            RationDecision.Status.valueOf(rows.getString("status_name")),
                            predisposition,
                            generosity,
                            rows.getInt("sharing_bonus"),
                            rows.getInt("reciprocity_bonus"),
                            rows.getBoolean("other_hungrier"),
                            rows.getInt("hunger_penalty"),
                            rows.getBoolean("urgent"),
                        ),
                    )
                }
            }
        }
        return Histories(hunger, shares, decisions)
    }

    internal data class Histories(
        val hunger: Map<Long, List<Long>>,
        val shares: Map<Long, Map<Long, Int>>,
        val decisions: Map<Long, RationDecision>,
    ) {
        fun forColonist(id: Long, generosityAdjustment: Int): ScarcityMemory {
            return ScarcityMemory(
                hunger.getOrDefault(id, mutableListOf<Long>()),
                shares.getOrDefault(id, emptyMap()),
                decisions.get(id),
                generosityAdjustment,
            )
        }

        companion object {
            val EMPTY: Histories =
                Histories(
                    emptyMap(),
                    emptyMap(),
                    emptyMap(),
                )
        }
    }
}
