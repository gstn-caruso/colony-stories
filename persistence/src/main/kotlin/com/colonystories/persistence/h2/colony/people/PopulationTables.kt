package com.colonystories.persistence.h2.colony.people

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.persistence.h2.jdbc.RowChanges
import com.colonystories.simulation.colony.army.Army
import com.colonystories.simulation.colony.population.Population
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Statement
import java.time.LocalDate

internal object PopulationTables {
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS settlement_population (
                world_id INTEGER PRIMARY KEY REFERENCES colony(world_id) ON DELETE CASCADE,
                immigration_week BIGINT NOT NULL CHECK (immigration_week >= 0),
                training_cell INTEGER, defense_post BIGINT REFERENCES buildings(id)
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS households (
                id BIGINT PRIMARY KEY, world_id INTEGER NOT NULL REFERENCES settlement_population(world_id) ON DELETE CASCADE,
                first_id BIGINT NOT NULL REFERENCES colonists(id), second_id BIGINT NOT NULL REFERENCES colonists(id),
                home_id BIGINT REFERENCES buildings(id), due_day BIGINT, CHECK (first_id < second_id)
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS resident_dates (
                colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
                born_day BIGINT NOT NULL, arrived_day BIGINT, household_id BIGINT REFERENCES households(id),
                lesson_ticks INTEGER NOT NULL CHECK (lesson_ticks >= 0)
            )
            """.trimIndent(),
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS army_recruits (
                colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
                practice_ticks INTEGER NOT NULL CHECK (practice_ticks BETWEEN 0 AND ${Army.TRAINING_TICKS}),
                equipped BOOLEAN NOT NULL, last_intercept BIGINT
            )
            """.trimIndent(),
        )
    }

    fun collect(changes: RowChanges, population: Population, army: Army, width: Int) {
        val state = changes.table("settlement_population", "world_id", "immigration_week, training_cell, defense_post")
        state.add(1, population.lastImmigrationWeek, army.yard?.let { Columns.index(it, width) }, army.postId)
        val households = changes.table("households", "id", "world_id, first_id, second_id, home_id, due_day")
        for ((id, family) in population.households) {
            households.add(id, 1, family.first, family.second, family.homeId, family.dueOn?.toEpochDay())
        }
        val residents = changes.table("resident_dates", "colonist_id", "born_day, arrived_day, household_id, lesson_ticks")
        for ((id, resident) in population.residents) {
            residents.add(id, resident.bornOn.toEpochDay(), resident.arrivedOn?.toEpochDay(), resident.householdId, resident.lessonTicks)
        }
        val recruits = changes.table("army_recruits", "colonist_id", "practice_ticks, equipped, last_intercept")
        for ((id, recruit) in army.recruits) {
            recruits.add(id, recruit.practiceTicks, recruit.equipped, recruit.lastInterceptAt)
        }
    }

    fun read(db: Connection, width: Int, height: Int): Pair<Population, Army> = db.createStatement().use { sql ->
        val households = sql.executeQuery("SELECT * FROM households ORDER BY id").use { row ->
            buildMap {
                while (row.next()) {
                    put(row.getLong("id"), Population.Household(
                        row.getLong("first_id"), row.getLong("second_id"), row.optionalLong("home_id"), row.localDate("due_day"),
                    ))
                }
            }
        }
        val residents = sql.executeQuery("SELECT * FROM resident_dates ORDER BY colonist_id").use { row ->
            buildMap {
                while (row.next()) {
                    put(row.getLong("colonist_id"), Population.Resident(
                        checkNotNull(row.localDate("born_day")), row.localDate("arrived_day"), row.optionalLong("household_id"), row.getInt("lesson_ticks"),
                    ))
                }
            }
        }
        val recruits = sql.executeQuery("SELECT * FROM army_recruits ORDER BY colonist_id").use { row ->
            buildMap {
                while (row.next()) {
                    put(row.getLong("colonist_id"), Army.Recruit(
                        row.getInt("practice_ticks"), row.getBoolean("equipped"), row.optionalLong("last_intercept"),
                    ))
                }
            }
        }
        sql.executeQuery("SELECT * FROM settlement_population WHERE world_id = 1").use { row ->
            require(row.next()) { "Falta el estado de población y ejército" }
            Population(row.getLong("immigration_week"), residents, households) to
                Army(Columns.cell(row, "training_cell", width, height), row.optionalLong("defense_post"), recruits)
        }
    }

    private fun ResultSet.localDate(column: String): LocalDate? = optionalLong(column)?.let(LocalDate::ofEpochDay)

    private fun ResultSet.optionalLong(column: String): Long? = getLong(column).takeUnless { wasNull() }
}
