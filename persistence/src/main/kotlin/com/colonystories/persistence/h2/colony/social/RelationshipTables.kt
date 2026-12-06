package com.colonystories.persistence.h2.colony.social

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.social.Conversation
import com.colonystories.simulation.colony.social.Relationship
import com.colonystories.simulation.colony.social.Relationship.Direction
import com.colonystories.simulation.colony.social.Relationship.FoodGesture
import java.sql.Connection
import java.sql.Statement

internal object RelationshipTables {
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colonist_relationships (
              from_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              to_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              trust INTEGER NOT NULL CHECK (trust BETWEEN -4 AND 4),
              gesture_tick BIGINT CHECK (gesture_tick > 0), gesture_kind VARCHAR,
              PRIMARY KEY (from_id, to_id), CHECK (from_id <> to_id),
              CHECK ((gesture_tick IS NULL) = (gesture_kind IS NULL)))
            """.trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS last_conversation (
              world_id INTEGER PRIMARY KEY REFERENCES colony(world_id) ON DELETE CASCADE,
              tick BIGINT NOT NULL CHECK (tick > 0), topic VARCHAR NOT NULL,
              initiator_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              listener_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
              initiator_favors BOOLEAN NOT NULL, listener_favors BOOLEAN NOT NULL,
              last_tie_starter_id BIGINT,
              CHECK (initiator_id <> listener_id),
              CHECK (last_tie_starter_id IN (initiator_id, listener_id)))
            """.trimIndent()
        )
    }

    fun write(db: Connection, colony: ColonySnapshot) {
        db.prepareStatement(
            """
            INSERT INTO colonist_relationships (from_id, to_id, trust, gesture_tick, gesture_kind)
            VALUES (?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { row ->
            for (entry in colony.relationships) {
                val direction = entry.key
                val relationship = entry.value
                row.setLong(1, direction.fromId)
                row.setLong(2, direction.toId)
                row.setInt(3, relationship.trust)
                row.setObject(4, relationship.lastFoodGesture?.tick)
                row.setString(5, relationship.lastFoodGesture?.kind?.name)
                row.addBatch()
            }
            row.executeBatch()
        }
        val conversation = colony.lastConversation ?: return
        db.prepareStatement(
            """
            INSERT INTO last_conversation (world_id, tick, topic, initiator_id, listener_id,
                                           initiator_favors, listener_favors, last_tie_starter_id)
            VALUES (1, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { row ->
            row.setLong(1, conversation.tick)
            row.setString(2, conversation.topic.name)
            row.setLong(3, conversation.initiatorId)
            row.setLong(4, conversation.listenerId)
            row.setBoolean(5, conversation.initiatorFavorsIdeal)
            row.setBoolean(6, conversation.listenerFavorsIdeal)
            row.setObject(7, conversation.lastTieStarterId)
            row.executeUpdate()
        }
    }

    fun readRelationships(db: Connection): Map<Direction, Relationship> = buildMap {
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM colonist_relationships").use { rows ->
                while (rows.next()) {
                    val direction = Direction(rows.getLong("from_id"), rows.getLong("to_id"))
                    val gesture = rows.getString("gesture_kind")?.let { kind ->
                        FoodGesture(rows.getLong("gesture_tick"), FoodGesture.Kind.valueOf(kind))
                    }
                    put(direction, Relationship(rows.getInt("trust"), gesture))
                }
            }
        }
    }

    fun readConversation(db: Connection): Conversation? =
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM last_conversation WHERE world_id = 1").use { row ->
                if (!row.next()) return null
                val lastTieStarter = row.getLong("last_tie_starter_id")
                val tieStarterId = if (row.wasNull()) null else lastTieStarter
                Conversation(
                    row.getLong("tick"),
                    Conversation.Topic.valueOf(row.getString("topic")),
                    row.getLong("initiator_id"),
                    row.getLong("listener_id"),
                    row.getBoolean("initiator_favors"),
                    row.getBoolean("listener_favors"),
                    tieStarterId,
                )
            }
        }
}
