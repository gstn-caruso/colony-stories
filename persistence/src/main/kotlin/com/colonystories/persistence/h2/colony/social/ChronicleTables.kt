package com.colonystories.persistence.h2.colony.social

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
              entry_order INTEGER PRIMARY KEY CHECK (entry_order BETWEEN 0 AND ${ColonySnapshot.CHRONICLE_LIMIT - 1}),
              tick BIGINT NOT NULL CHECK (tick > 0),
              actor_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              other_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              topic VARCHAR, agreed BOOLEAN, food_gesture VARCHAR,
              actor_trust_change INTEGER NOT NULL, other_trust_change INTEGER NOT NULL,
              CHECK (actor_id <> other_id),
              CHECK ((food_gesture IS NULL AND topic IS NOT NULL AND agreed IS NOT NULL) OR
                     (food_gesture IS NOT NULL AND topic IS NULL AND agreed IS NULL AND actor_trust_change = 0)))
            """.trimIndent()
        )
    }

    fun write(db: Connection, entries: List<ChronicleEntry>) {
        db.prepareStatement(
            """
            INSERT INTO colony_chronicle (world_id, entry_order, tick, actor_id, other_id,
                                          topic, agreed, food_gesture, actor_trust_change, other_trust_change)
            VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { row ->
            entries.forEachIndexed { index, entry ->
                val talk = entry as? ChronicleEntry.Talk
                val food = entry as? ChronicleEntry.Food
                row.setInt(1, index)
                row.setLong(2, entry.tick)
                row.setLong(3, entry.actorId)
                row.setLong(4, entry.otherId)
                row.setString(5, talk?.topic?.name)
                row.setObject(6, talk?.agreed)
                row.setString(7, food?.kind?.name)
                row.setInt(8, entry.actorTrustChange)
                row.setInt(9, entry.otherTrustChange)
                row.addBatch()
            }
            row.executeBatch()
        }
    }

    fun read(db: Connection): List<ChronicleEntry> = buildList {
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM colony_chronicle ORDER BY entry_order").use { rows ->
                while (rows.next()) {
                    require(rows.getInt("entry_order") == size) { "Orden de la crónica inválido" }
                    val tick = rows.getLong("tick")
                    val actor = rows.getLong("actor_id")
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
    }
}
