package com.colonystories.persistence

import com.colonystories.economy.internal.Resource
import com.colonystories.simulation.ColonySnapshot.Colonist
import com.colonystories.simulation.MindState
import com.colonystories.simulation.MindState.*
import java.sql.Connection
import java.sql.PreparedStatement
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
              destination_cell INTEGER, units INTEGER NOT NULL, resource_kind VARCHAR, choice_reason VARCHAR NOT NULL)

            """
                .trimIndent()
        )
        sql.execute(
            "ALTER TABLE colonist_minds ADD COLUMN IF NOT EXISTS repression_tick BIGINT DEFAULT 0 NOT NULL"
        )
        sql.execute("ALTER TABLE colonist_minds ADD COLUMN IF NOT EXISTS substitution_cell INTEGER")
        sql.execute(
            "ALTER TABLE colonist_minds ADD COLUMN IF NOT EXISTS identification_figure BIGINT DEFAULT 0 NOT NULL"
        )
        sql.execute(
            "ALTER TABLE colonist_minds ADD COLUMN IF NOT EXISTS identification_tick BIGINT DEFAULT 0 NOT NULL"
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
                    identification_figure, identification_tick)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)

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
                                    ColonyTables.writeJob(minds, 8, duty.postponed, width)
                                    val dynamics = mind.dynamics
                                    minds.setLong(15, dynamics.repressionTick)
                                    val target = dynamics.substitutionTarget
                                    minds.setObject(
                                        16,
                                        if (target == null) null
                                        else ColonyTables.index(target, width),
                                    )
                                    minds.setLong(17, dynamics.identificationFigure)
                                    minds.setLong(18, dynamics.identificationTick)
                                    minds.addBatch()
                                    var order = 0
                                    for (memory in mind.food) {
                                        memories.setLong(1, id)
                                        memories.setInt(2, order++)
                                        memories.setInt(3, ColonyTables.index(memory.cell, width))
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
    fun read(db: Connection, width: Int, height: Int, schema: Int): MutableMap<Long, MindState> {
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
                                ColonyTables.requiredCell(rows, "cell", width, height),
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
                    val resource = rows.getString("resource_kind")
                    val job =
                        ColonyTables.readJob(
                            rows,
                            width,
                            height,
                            if (resource == null) null else Resource.valueOf(resource),
                            schema,
                        )
                    val duty =
                        Duty(
                            rows.getInt("duty_gains"),
                            job,
                            rows.getBoolean("duty_learned"),
                            rows.getBoolean("resting"),
                            rows.getLong("duty_guilt_tick"),
                        )
                    val traces: Map<MindState.Decision, MindState.Trace> =
                        decisions.getOrDefault(id, emptyMap())
                    val dynamics =
                        if (schema < 14) Dynamics.EMPTY
                        else
                            Dynamics(
                                rows.getLong("repression_tick"),
                                ColonyTables.cell(rows, "substitution_cell", width, height),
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
}
