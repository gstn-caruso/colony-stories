package com.colonystories.persistence.h2.colony.people

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.colonists.food.RationDecision
import com.colonystories.simulation.colonists.food.ScarcityMemory
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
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
              urgent BOOLEAN NOT NULL, generosity INTEGER NOT NULL)

            """
                .trimIndent()
        )
    }

    fun collect(changes: RowChanges, people: List<Colonist>, width: Int) {
        val hunger = changes.table("hunger_memories", "colonist_id, episode_tick", "")
        val shares = changes.table("ration_shares_received", "colonist_id, giver_id", "shares")
        val decisions = changes.table(
            "ration_decisions", "colonist_id", "decision_tick, other_id, ration_cell, status_name, predisposition, " +
                "sharing_bonus, reciprocity_bonus, other_hungrier, hunger_penalty, urgent, generosity",
        )
        for (person in people) {
            for (tick in person.scarcity.maximumHungerTicks) hunger.add(person.id, tick)
            for ((giver, portions) in person.scarcity.sharesReceived) shares.add(person.id, giver, portions)
            val decision = person.scarcity.lastDecision ?: continue
            decisions.add(
                person.id, decision.tick, decision.otherId, Columns.index(decision.ration, width), decision.status.name,
                decision.predisposition, decision.sharingBonus, decision.reciprocityBonus, decision.otherHungrier,
                decision.hungerPenalty, decision.urgent, decision.generosity,
            )
        }
    }

    @Throws(SQLException::class)
    fun read(db: Connection, width: Int, height: Int): Histories {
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
                    val generosity = rows.getInt("generosity")
                    decisions.put(
                        rows.getLong("colonist_id"),
                        RationDecision(
                            rows.getLong("decision_tick"),
                            rows.getLong("other_id"),
                            Columns.requiredCell(rows, "ration_cell", width, height),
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

    }
}
