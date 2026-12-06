package com.colonystories.persistence.h2.colony.social

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.social.ChronicleEntry
import com.colonystories.simulation.colony.social.Conversation
import com.colonystories.simulation.colony.social.Relationship.FoodGesture
import java.sql.Connection
import java.sql.Statement

internal object ChronicleTables {
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colony_chronicle (
              world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
              reverse_order INTEGER NOT NULL CHECK (reverse_order BETWEEN 0 AND ${ColonySnapshot.CHRONICLE_LIMIT - 1}),
              tick BIGINT NOT NULL CHECK (tick > 0),
              actor_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              other_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              topic VARCHAR, agreed BOOLEAN, food_gesture VARCHAR,
              actor_trust_change INTEGER NOT NULL, other_trust_change INTEGER NOT NULL,
              PRIMARY KEY (tick, reverse_order),
              CHECK (actor_id <> other_id),
              CHECK ((food_gesture IS NULL AND topic IS NOT NULL AND agreed IS NOT NULL) OR
                     (food_gesture IS NOT NULL AND topic IS NULL AND agreed IS NULL AND actor_trust_change = 0)))
            """.trimIndent()
        )
    }

    fun createMilestones(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colony_milestones (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                reverse_order INTEGER NOT NULL CHECK (reverse_order BETWEEN 0 AND ${ColonySnapshot.CHRONICLE_LIMIT - 1}),
                tick BIGINT NOT NULL CHECK (tick > 0),
                kind VARCHAR NOT NULL, subject_id BIGINT NOT NULL CHECK (subject_id > 0),
                PRIMARY KEY (tick, reverse_order)
            )
            """.trimIndent(),
        )
    }

    fun collect(changes: RowChanges, entries: List<ChronicleEntry>) {
        val chronicle = changes.table(
            "colony_chronicle", "tick, reverse_order", "world_id, actor_id, other_id, " +
                "topic, agreed, food_gesture, actor_trust_change, other_trust_change",
        )
        val milestones = changes.table("colony_milestones", "tick, reverse_order", "world_id, kind, subject_id")
        var previousTick = -1L
        var order = 0
        for (entry in entries.asReversed()) {
            if (entry.tick != previousTick) order = 0
            previousTick = entry.tick
            if (entry is ChronicleEntry.Milestone) {
                milestones.add(entry.tick, order++, 1, entry.kind.name, entry.actorId)
                continue
            }
            val talk = entry as? ChronicleEntry.Talk
            val food = entry as? ChronicleEntry.Food
            chronicle.add(entry.tick, order++, 1, entry.actorId, entry.otherId, talk?.topic?.name,
                talk?.agreed, food?.kind?.name, entry.actorTrustChange, entry.otherTrustChange)
        }
    }

    fun read(db: Connection, hasMilestones: Boolean): List<ChronicleEntry> = buildList<ChronicleEntry> {
        db.createStatement().use { sql ->
            val conversations = "SELECT tick, reverse_order, actor_id, other_id, topic, agreed, food_gesture, " +
                "actor_trust_change, other_trust_change, CAST(NULL AS VARCHAR) AS milestone FROM colony_chronicle"
            val milestones = " UNION ALL SELECT tick, reverse_order, subject_id, NULL, NULL, NULL, NULL, " +
                "NULL, NULL, kind FROM colony_milestones"
            val query = conversations + (if (hasMilestones) milestones else "") + " ORDER BY tick DESC, reverse_order"
            sql.executeQuery(query).use { rows ->
                var previousTick = -1L
                var order = 0
                while (rows.next()) {
                    val tick = rows.getLong("tick")
                    if (tick != previousTick) order = 0
                    require(rows.getInt("reverse_order") == order++) { "Orden de la crónica inválido" }
                    previousTick = tick
                    val actor = rows.getLong("actor_id")
                    val milestone = rows.getString("milestone")
                    if (milestone != null) {
                        add(ChronicleEntry.Milestone(tick, ChronicleEntry.Milestone.Kind.valueOf(milestone), actor))
                        continue
                    }
                    val other = rows.getLong("other_id")
                    val otherChange = rows.getInt("other_trust_change")
                    val gesture = rows.getString("food_gesture")
                    add(
                        if (gesture == null) {
                            ChronicleEntry.Talk(
                                tick, actor, other,
                                Conversation.Topic.valueOf(rows.getString("topic")),
                                rows.getBoolean("agreed"), rows.getInt("actor_trust_change"), otherChange,
                            )
                        } else {
                            ChronicleEntry.Food(tick, actor, other, FoodGesture.Kind.valueOf(gesture), otherChange)
                        }
                    )
                }
            }
        }
    }.asReversed()
}
