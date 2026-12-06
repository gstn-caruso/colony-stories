package com.colonystories.persistence.h2.colony.people

import com.colonystories.persistence.h2.jdbc.Columns
import com.colonystories.simulation.colonists.mind.MindState
import com.colonystories.simulation.colonists.mind.MindState.*
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.economy.Resource
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.util.EnumMap

internal object MindTables {
    @Throws(SQLException::class)
    fun create(sql: Statement) {
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS colonist_minds (
              colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
              duty_gains INTEGER NOT NULL, duty_learned BOOLEAN NOT NULL, resting BOOLEAN NOT NULL,
              duty_guilt_tick BIGINT NOT NULL, solidarity_guilt_tick BIGINT NOT NULL, kept_meal_tick BIGINT NOT NULL,
              action_name VARCHAR NOT NULL, building_id BIGINT NOT NULL, source_cell INTEGER,
              destination_cell INTEGER, units INTEGER NOT NULL, resource_kind VARCHAR, choice_reason VARCHAR NOT NULL,
              repression_tick BIGINT NOT NULL, substitution_cell INTEGER,
              identification_figure BIGINT NOT NULL, identification_tick BIGINT NOT NULL,
              remembered_stack BIGINT NOT NULL)

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS food_memories (
              colonist_id BIGINT NOT NULL REFERENCES colonist_minds(colonist_id) ON DELETE CASCADE,
              memory_order INTEGER NOT NULL, cell INTEGER NOT NULL, seen_tick BIGINT NOT NULL,
              PRIMARY KEY (colonist_id, memory_order))

            """
                .trimIndent()
        )
        sql.execute(
            """
            CREATE TABLE IF NOT EXISTS mind_decisions (
              colonist_id BIGINT NOT NULL REFERENCES colonist_minds(colonist_id) ON DELETE CASCADE,
              category VARCHAR NOT NULL, decision_tick BIGINT NOT NULL, conscious VARCHAR NOT NULL,
              preconscious VARCHAR NOT NULL, unconscious VARCHAR NOT NULL, calculation VARCHAR NOT NULL,
              outcome VARCHAR NOT NULL, PRIMARY KEY (colonist_id, category))

            """
                .trimIndent()
        )
    }

    @Throws(SQLException::class)
    fun write(db: Connection, people: List<Colonist>, width: Int) {
        db.prepareStatement(
                """
                INSERT INTO colonist_minds(colonist_id, duty_gains, duty_learned, resting, duty_guilt_tick,
                    solidarity_guilt_tick, kept_meal_tick, action_name, building_id, source_cell,
                    destination_cell, units, resource_kind, choice_reason, repression_tick, substitution_cell,
                    identification_figure, identification_tick, remembered_stack)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)

                """
                    .trimIndent()
            )
            .use { minds ->
                db.prepareStatement(
                        """
                        INSERT INTO food_memories(colonist_id, memory_order, cell, seen_tick) VALUES (?,?,?,?)

                        """
                            .trimIndent()
                    )
                    .use { memories ->
                        db.prepareStatement(
                                """
                                INSERT INTO mind_decisions(colonist_id, category, decision_tick, conscious, preconscious,
                                    unconscious, calculation, outcome) VALUES (?,?,?,?,?,?,?,?)

                                """
                                    .trimIndent()
                            )
                            .use { decisions ->
                                for (person in people) {
                                    val mind = person.mind
                                    if (mind == MindState.EMPTY) continue
                                    val id = person.id
                                    val duty = mind.duty
                                    minds.setLong(1, id)
                                    minds.setInt(2, duty.gains)
                                    minds.setBoolean(3, duty.learned)
                                    minds.setBoolean(4, duty.resting)
                                    minds.setLong(5, duty.guiltTick)
                                    minds.setLong(6, mind.solidarityGuiltTick)
                                    minds.setLong(7, mind.keptMealTick)
                                    writePostponedJob(minds, duty.postponed, width)
                                    val dynamics = mind.dynamics
                                    minds.setLong(15, dynamics.repressionTick)
                                    val target = dynamics.substitutionTarget
                                    minds.setObject(
                                        16,
                                        if (target == null) null
                                        else Columns.index(target, width),
                                    )
                                    minds.setLong(17, dynamics.identificationFigure)
                                    minds.setLong(18, dynamics.identificationTick)
                                    minds.addBatch()
                                    var order = 0
                                    for (memory in mind.food) {
                                        memories.setLong(1, id)
                                        memories.setInt(2, order++)
                                        memories.setInt(3, Columns.index(memory.cell, width))
                                        memories.setLong(4, memory.seenTick)
                                        memories.addBatch()
                                    }
                                    writeTrace(
                                        decisions,
                                        id,
                                        MindState.Decision.RATION,
                                        mind.ration,
                                    )
                                    writeTrace(decisions, id, MindState.Decision.WORK, mind.work)
                                    writeTrace(decisions, id, MindState.Decision.REST, mind.rest)
                                }
                                minds.executeBatch()
                                memories.executeBatch()
                                decisions.executeBatch()
                            }
                    }
            }
    }

    @Throws(SQLException::class)
    private fun writeTrace(
        row: PreparedStatement,
        id: Long,
        category: MindState.Decision,
        trace: MindState.Trace?,
    ) {
        if (trace == null) return
        row.setLong(1, id)
        row.setString(2, category.name)
        row.setLong(3, trace.tick)
        row.setString(4, trace.conscious)
        row.setString(5, trace.preconscious)
        row.setString(6, trace.unconscious)
        row.setString(7, trace.calculation)
        row.setString(8, trace.outcome)
        row.addBatch()
    }

    @Throws(SQLException::class)
    fun read(db: Connection, width: Int, height: Int): MutableMap<Long, MindState> {
        val memories: MutableMap<Long, MutableList<FoodMemory>> =
            HashMap<Long, MutableList<FoodMemory>>()
        val decisions: MutableMap<Long, MutableMap<MindState.Decision, MindState.Trace>> =
            HashMap<Long, MutableMap<MindState.Decision, MindState.Trace>>()
        val minds: MutableMap<Long, MindState> = HashMap<Long, MindState>()
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM food_memories ORDER BY memory_order").use { rows ->
                while (rows.next()) {
                    memories
                        .computeIfAbsent(rows.getLong("colonist_id")) { id: kotlin.Long? ->
                            java.util.ArrayList<FoodMemory>()
                        }
                        .add(
                            FoodMemory(
                                Columns.requiredCell(rows, "cell", width, height),
                                rows.getLong("seen_tick"),
                            )
                        )
                }
            }
            sql.executeQuery("SELECT * FROM mind_decisions").use { rows ->
                while (rows.next()) {
                    decisions
                        .computeIfAbsent(rows.getLong("colonist_id")) { id: Long? ->
                            EnumMap<MindState.Decision, MindState.Trace>(
                                MindState.Decision::class.java
                            )
                        }
                        .put(
                            MindState.Decision.valueOf(rows.getString("category")),
                            MindState.Trace(
                                rows.getLong("decision_tick"),
                                rows.getString("conscious"),
                                rows.getString("preconscious"),
                                rows.getString("unconscious"),
                                rows.getString("calculation"),
                                rows.getString("outcome"),
                            ),
                        )
                }
            }
            sql.executeQuery("SELECT * FROM colonist_minds").use { rows ->
                while (rows.next()) {
                    val id = rows.getLong("colonist_id")
                    val duty =
                        Duty(
                            rows.getInt("duty_gains"),
                            readPostponedJob(rows, width, height),
                            rows.getBoolean("duty_learned"),
                            rows.getBoolean("resting"),
                            rows.getLong("duty_guilt_tick"),
                        )
                    val traces: Map<MindState.Decision, MindState.Trace> =
                        decisions.getOrDefault(id, emptyMap())
                    val dynamics = Dynamics(
                        rows.getLong("repression_tick"),
                        Columns.cell(rows, "substitution_cell", width, height),
                        rows.getLong("identification_figure"),
                        rows.getLong("identification_tick"),
                    )
                    minds.put(
                        id,
                        MindState(
                            memories.getOrDefault(id, mutableListOf<FoodMemory>()),
                            duty,
                            rows.getLong("solidarity_guilt_tick"),
                            rows.getLong("kept_meal_tick"),
                            traces.get(MindState.Decision.RATION),
                            traces.get(MindState.Decision.WORK),
                            traces.get(MindState.Decision.REST),
                            dynamics,
                        ),
                    )
                }
            }
        }
        return minds
    }

    private fun writePostponedJob(row: PreparedStatement, job: Job, width: Int) {
        row.setString(8, job.action.name)
        row.setLong(9, job.buildingId)
        row.setObject(10, job.source?.let { Columns.index(it, width) })
        row.setObject(11, job.destination?.let { Columns.index(it, width) })
        row.setInt(12, job.units)
        row.setString(13, job.resource?.name)
        row.setString(14, job.reason.name)
        row.setLong(19, job.sourceStackId)
    }

    private fun readPostponedJob(row: ResultSet, width: Int, height: Int): Job = Job(
        Action.valueOf(row.getString("action_name")),
        row.getLong("building_id"),
        Columns.cell(row, "source_cell", width, height),
        Columns.cell(row, "destination_cell", width, height),
        row.getInt("units"),
        row.getString("resource_kind")?.let(Resource::valueOf),
        JobReason.valueOf(row.getString("choice_reason")),
        row.getLong("remembered_stack"),
    )
}
