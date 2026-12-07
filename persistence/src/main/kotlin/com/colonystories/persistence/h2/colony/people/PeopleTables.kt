package com.colonystories.persistence.h2.colony.people

import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.persistence.h2.colony.work.WorkTables
import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Gender
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.economy.ItemStack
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

    fun addGender(sql: Statement) {
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS gender_name VARCHAR DEFAULT 'FEMININE' NOT NULL")
    }

    fun addWorkplaces(sql: Statement) {
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS repair_workshop_id BIGINT DEFAULT 0 NOT NULL")
        sql.execute("ALTER TABLE colonists ADD COLUMN IF NOT EXISTS teaching_school_id BIGINT DEFAULT 0 NOT NULL")
    }

    fun collect(changes: RowChanges, people: List<Colonist>, slots: Map<Role, Int>, width: Int) {
        val colonists = changes.table(
            "colonists", "id", "world_id, person_name, position, role_name, hunger, health, " +
                "boldness_adjustment, fatigue, generosity_adjustment, gender_name, repair_workshop_id, teaching_school_id",
        )
        val experience = changes.table("profession_experience", "colonist_id, role_name", "points")
        for (person in people) {
            colonists.add(
                person.id, 1, person.name, Columns.index(person.position, width), person.role.name,
                person.hunger, person.health, person.boldnessAdjustment, person.fatigue, person.scarcity.generosityAdjustment,
                person.gender.name, if (person.role == Role.REPAIR) person.workplaceId else 0,
                if (person.role == Role.TEACH) person.workplaceId else 0,
            )
            for ((role, points) in person.experience) experience.add(person.id, role.name, points)
        }
        val positions = changes.table("profession_slots", "world_id, role_name", "slots")
        for ((role, count) in slots) positions.add(1, role.name, count)
        ScarcityTables.collect(changes, people, width)
        MindTables.collect(changes, people, width)
    }

    fun read(
        db: Connection, width: Int, height: Int, cargo: Map<Long, ItemStack>, work: WorkTables.State,
        hasPopulation: Boolean, hasRepairWorkshops: Boolean, hasSchoolStaff: Boolean,
    ): State {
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
                    val stack = cargo[id]
                    val role = Role.valueOf(rows.getString("role_name"))
                    colonists.add(
                        Colonist(
                            id,
                            rows.getString("person_name"),
                            Columns.requiredCell(rows, "position", width, height),
                            role,
                            stack?.resource,
                            stack?.units ?: 0,
                            work.jobs.getOrDefault(id, Job.IDLE),
                            rows.getInt("hunger"),
                            rows.getInt("health"),
                            work.paused.getOrDefault(id, Job.IDLE),
                            experience[id].orEmpty(),
                            rows.getInt("boldness_adjustment"),
                            rows.getInt("fatigue"),
                            scarcity.forColonist(id, rows.getInt("generosity_adjustment")),
                            minds.getOrDefault(id, MindState.EMPTY),
                            stack?.importedWood ?: 0,
                            stack?.id ?: 0,
                            if (hasPopulation) Gender.valueOf(rows.getString("gender_name")) else Gender.forFounder(id),
                            when {
                                role == Role.REPAIR && hasRepairWorkshops -> rows.getLong("repair_workshop_id")
                                role == Role.TEACH && hasSchoolStaff -> rows.getLong("teaching_school_id")
                                else -> 0
                            },
                        ),
                    )
                }
            }
        }
        return State(colonists, slots)
    }
}
