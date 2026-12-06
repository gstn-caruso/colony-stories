package com.colonystories.persistence.h2.colony.people

import com.colonystories.persistence.h2.colony.InventoryAndWorkTables
import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import java.sql.Connection
import java.sql.Statement
import java.util.EnumMap

/** Guarda las necesidades, los oficios y la memoria de los colonos. */
internal object PeopleTables {
    data class State(val colonists: List<Colonist>, val slots: Map<Role, Int>)

    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colonists (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                id BIGINT PRIMARY KEY, person_name VARCHAR NOT NULL, position INTEGER NOT NULL,
                role_name VARCHAR NOT NULL, hunger INTEGER NOT NULL, health INTEGER NOT NULL,
                boldness_adjustment INTEGER NOT NULL, fatigue INTEGER NOT NULL, generosity_adjustment INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS profession_slots (
                world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE,
                role_name VARCHAR NOT NULL, slots INTEGER NOT NULL CHECK (slots > 0),
                PRIMARY KEY (world_id, role_name)
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS profession_experience (
                colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
                role_name VARCHAR NOT NULL, points INTEGER NOT NULL CHECK (points > 0),
                PRIMARY KEY (colonist_id, role_name)
            )
            """.trimIndent(),
        )
        ScarcityTables.create(sql)
        MindTables.create(sql)
    }

    fun write(db: Connection, people: List<Colonist>, slots: Map<Role, Int>, width: Int) {
        db.prepareStatement(
            """
            INSERT INTO colonists(world_id, id, person_name, position, role_name, hunger,
                                  health, boldness_adjustment, fatigue, generosity_adjustment)
            VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
        ).use { row ->
            for (person in people) {
                row.setLong(1, person.id)
                row.setString(2, person.name)
                row.setInt(3, Columns.index(person.position, width))
                row.setString(4, person.role.name)
                row.setInt(5, person.hunger)
                row.setInt(6, person.health)
                row.setInt(7, person.boldnessAdjustment)
                row.setInt(8, person.fatigue)
                row.setInt(9, person.scarcity.generosityAdjustment)
                row.addBatch()
            }
            row.executeBatch()
        }
        db.prepareStatement("INSERT INTO profession_slots VALUES (1, ?, ?)").use { row ->
            for ((role, count) in slots) {
                row.setString(1, role.name)
                row.setInt(2, count)
                row.addBatch()
            }
            row.executeBatch()
        }
        db.prepareStatement("INSERT INTO profession_experience VALUES (?, ?, ?)").use { row ->
            for (person in people) {
                for ((role, points) in person.experience) {
                    row.setLong(1, person.id)
                    row.setString(2, role.name)
                    row.setInt(3, points)
                    row.addBatch()
                }
            }
            row.executeBatch()
        }
        ScarcityTables.write(db, people, width)
        MindTables.write(db, people, width)
    }

    fun read(db: Connection, width: Int, height: Int, inventory: InventoryAndWorkTables.State): State {
        val scarcity = ScarcityTables.read(db, width, height)
        val minds = MindTables.read(db, width, height)
        val slots = EnumMap<Role, Int>(Role::class.java)
        val experience = mutableMapOf<Long, MutableMap<Role, Int>>()
        val colonists = mutableListOf<Colonist>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT role_name, slots FROM profession_slots").use { rows ->
                while (rows.next()) slots[Role.valueOf(rows.getString("role_name"))] = rows.getInt("slots")
            }
            sql.executeQuery("SELECT * FROM profession_experience").use { rows ->
                while (rows.next()) {
                    val person = experience.getOrPut(rows.getLong("colonist_id")) { EnumMap(Role::class.java) }
                    person[Role.valueOf(rows.getString("role_name"))] = rows.getInt("points")
                }
            }
            sql.executeQuery("SELECT * FROM colonists ORDER BY id").use { rows ->
                while (rows.next()) {
                    val id = rows.getLong("id")
                    val stack = inventory.cargo[id]
                    colonists.add(
                        Colonist(
                            id,
                            rows.getString("person_name"),
                            Columns.requiredCell(rows, "position", width, height),
                            Role.valueOf(rows.getString("role_name")),
                            stack?.resource,
                            stack?.units ?: 0,
                            inventory.jobs.getOrDefault(id, Job.IDLE),
                            rows.getInt("hunger"),
                            rows.getInt("health"),
                            inventory.paused.getOrDefault(id, Job.IDLE),
                            experience[id].orEmpty(),
                            rows.getInt("boldness_adjustment"),
                            rows.getInt("fatigue"),
                            scarcity.forColonist(id, rows.getInt("generosity_adjustment")),
                            minds.getOrDefault(id, MindState.EMPTY),
                            stack?.importedWood ?: 0,
                            stack?.id ?: 0,
                        ),
                    )
                }
            }
        }
        return State(colonists, slots)
    }
}
