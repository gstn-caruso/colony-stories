package com.colonystories.persistence.h2.colony.people

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.colony.ColonySnapshot.Gender
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.population.Deceased
import com.colonystories.simulation.colony.population.Grave
import com.colonystories.simulation.colony.population.LifeEvent
import com.colonystories.simulation.colony.population.LifeStage
import com.colonystories.simulation.colony.population.Population
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Statement
import java.time.LocalDate

internal object LifeTables {
    fun create(sql: Statement) {
        sql.execute("""CREATE TABLE IF NOT EXISTS person_ids (
            id BIGINT PRIMARY KEY, world_id INTEGER NOT NULL REFERENCES colony(world_id) ON DELETE CASCADE)""")
        sql.execute("MERGE INTO person_ids (id, world_id) KEY(id) SELECT id, 1 FROM colonists")
        // These references describe past events and kinship, and must survive departure from the active roster.
        val historical = listOf("HOUSEHOLDS", "COLONY_CHRONICLE", "COLONIST_RELATIONSHIPS", "LAST_CONVERSATION", "TRADE_BALLOTS", "TRADE_REACTIONS")
        for (table in historical) {
            val references = sql.connection.metaData.getImportedKeys(null, "PUBLIC", table).use { rows ->
                buildList {
                    while (rows.next()) if (rows.getString("PKTABLE_NAME") == "COLONISTS") {
                        add(rows.getString("FK_NAME") to rows.getString("FKCOLUMN_NAME"))
                    }
                }
            }
            for ((key, column) in references) {
                sql.execute("ALTER TABLE $table ADD CONSTRAINT IF NOT EXISTS life_${table}_$column FOREIGN KEY ($column) REFERENCES person_ids(id)")
                sql.execute("ALTER TABLE $table DROP CONSTRAINT \"$key\"")
            }
        }
        sql.execute("""CREATE TABLE IF NOT EXISTS personal_events (
            person_id BIGINT REFERENCES person_ids(id), ordinal INT NOT NULL, event_day BIGINT,
            kind VARCHAR NOT NULL, relative_id BIGINT REFERENCES person_ids(id), stage VARCHAR,
            PRIMARY KEY(person_id, ordinal))""")
        sql.execute("""CREATE TABLE IF NOT EXISTS deceased (
            id BIGINT PRIMARY KEY REFERENCES person_ids(id), name VARCHAR NOT NULL, gender VARCHAR NOT NULL,
            born_day BIGINT NOT NULL, arrived_day BIGINT, household_id BIGINT REFERENCES households(id), lessons INT NOT NULL,
            military BOOLEAN NOT NULL, death_tick BIGINT NOT NULL, location INT NOT NULL, cemetery BIGINT REFERENCES buildings(id),
            slot INT CHECK(slot BETWEEN 0 AND 5), carrier BIGINT REFERENCES colonists(id), carrying BOOLEAN NOT NULL, burial_day BIGINT)""")
        sql.execute("""CREATE TABLE IF NOT EXISTS lifetime_experience (
            id BIGINT REFERENCES deceased(id), profession VARCHAR NOT NULL, points INT NOT NULL, PRIMARY KEY(id, profession))""")
        sql.execute("ALTER TABLE work_assignments ADD COLUMN IF NOT EXISTS infant_id BIGINT REFERENCES colonists(id)")
    }

    fun identities(changes: RowChanges, population: Population) {
        val ids = changes.table("person_ids", "id", "world_id")
        for (id in population.residents.keys + population.deceased.keys) ids.add(id, 1)
    }

    fun collect(changes: RowChanges, population: Population, width: Int) {
        val events = changes.table("personal_events", "person_id, ordinal", "event_day, kind, relative_id, stage")
        val dead = changes.table("deceased", "id", "name, gender, born_day, arrived_day, household_id, lessons, military, death_tick, location, cemetery, slot, carrier, carrying, burial_day")
        val experience = changes.table("lifetime_experience", "id, profession", "points")
        for ((id, history) in population.histories) history.forEachIndexed { index, event ->
            events.add(id, index, event.date?.toEpochDay(), event.kind.name, event.relative, event.stage?.name)
        }
        for ((id, person) in population.deceased) {
            val resident = person.resident
            dead.add(id, person.name, person.gender.name, resident.bornOn.toEpochDay(), resident.arrivedOn?.toEpochDay(),
                resident.householdId, resident.lessonTicks, person.military, person.deathTick, Columns.index(person.location, width),
                person.grave?.cemetery, person.grave?.slot, person.carrier, person.carrying, person.buriedOn?.toEpochDay())
            for ((role, points) in person.experience) experience.add(id, role.name, points)
        }
    }

    fun read(db: Connection, population: Population, width: Int, height: Int): Population = db.createStatement().use { sql ->
        val events = mutableMapOf<Long, MutableList<LifeEvent>>()
        sql.executeQuery("SELECT * FROM personal_events ORDER BY person_id, ordinal").use { row ->
            while (row.next()) events.getOrPut(row.getLong("person_id")) { mutableListOf() }.add(
                LifeEvent(row.date("event_day"), LifeEvent.Kind.valueOf(row.getString("kind")), row.number("relative_id"),
                    row.getString("stage")?.let(LifeStage::valueOf)))
        }
        val experience = mutableMapOf<Long, MutableMap<Role, Int>>()
        sql.executeQuery("SELECT * FROM lifetime_experience").use { row ->
            while (row.next()) experience.getOrPut(row.getLong("id")) { mutableMapOf() }[Role.valueOf(row.getString("profession"))] = row.getInt("points")
        }
        val deceased = mutableMapOf<Long, Deceased>()
        sql.executeQuery("SELECT * FROM deceased ORDER BY id").use { row ->
            while (row.next()) {
                val id = row.getLong("id")
                val resident = Population.Resident(checkNotNull(row.date("born_day")), row.date("arrived_day"), row.number("household_id"), row.getInt("lessons"))
                deceased[id] = Deceased(row.getString("name"), Gender.valueOf(row.getString("gender")), resident,
                    experience[id].orEmpty(), row.getBoolean("military"), row.getLong("death_tick"), Columns.requiredCell(row, "location", width, height),
                    row.number("cemetery")?.let { Grave(it, Columns.requiredInt(row, "slot")) }, row.number("carrier"), row.getBoolean("carrying"), row.date("burial_day"))
            }
        }
        population.copy(histories = events, deceased = deceased)
    }

    private fun ResultSet.number(column: String) = getLong(column).takeUnless { wasNull() }
    private fun ResultSet.date(column: String) = number(column)?.let(LocalDate::ofEpochDay)
}
