package com.colonystories.persistence;

import com.colonystories.economy.internal.Resource;
import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.MindState;
import com.colonystories.simulation.MindState.Decision;
import com.colonystories.simulation.MindState.Duty;
import com.colonystories.simulation.MindState.Dynamics;
import com.colonystories.simulation.MindState.FoodMemory;
import com.colonystories.simulation.MindState.Trace;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class MindTables {
    private MindTables() {}

    static void create(Statement sql) throws SQLException {
        sql.execute("""
                CREATE TABLE IF NOT EXISTS colonist_minds (
                  colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
                  duty_gains INTEGER NOT NULL, duty_learned BOOLEAN NOT NULL, resting BOOLEAN NOT NULL,
                  duty_guilt_tick BIGINT NOT NULL, solidarity_guilt_tick BIGINT NOT NULL, kept_meal_tick BIGINT NOT NULL,
                  action_name VARCHAR NOT NULL, building_id BIGINT NOT NULL, source_cell INTEGER,
                  destination_cell INTEGER, units INTEGER NOT NULL, resource_kind VARCHAR, choice_reason VARCHAR NOT NULL)
                """);
        sql.execute("ALTER TABLE colonist_minds ADD COLUMN IF NOT EXISTS repression_tick BIGINT DEFAULT 0 NOT NULL");
        sql.execute("ALTER TABLE colonist_minds ADD COLUMN IF NOT EXISTS substitution_cell INTEGER");
        sql.execute("ALTER TABLE colonist_minds ADD COLUMN IF NOT EXISTS identification_figure BIGINT DEFAULT 0 NOT NULL");
        sql.execute("ALTER TABLE colonist_minds ADD COLUMN IF NOT EXISTS identification_tick BIGINT DEFAULT 0 NOT NULL");
        sql.execute("""
                CREATE TABLE IF NOT EXISTS food_memories (
                  colonist_id BIGINT NOT NULL REFERENCES colonist_minds(colonist_id) ON DELETE CASCADE,
                  memory_order INTEGER NOT NULL, cell INTEGER NOT NULL, seen_tick BIGINT NOT NULL,
                  PRIMARY KEY (colonist_id, memory_order))
                """);
        sql.execute("""
                CREATE TABLE IF NOT EXISTS mind_decisions (
                  colonist_id BIGINT NOT NULL REFERENCES colonist_minds(colonist_id) ON DELETE CASCADE,
                  category VARCHAR NOT NULL, decision_tick BIGINT NOT NULL, conscious VARCHAR NOT NULL,
                  preconscious VARCHAR NOT NULL, unconscious VARCHAR NOT NULL, calculation VARCHAR NOT NULL,
                  outcome VARCHAR NOT NULL, PRIMARY KEY (colonist_id, category))
                """);
    }

    static void write(Connection db, List<Colonist> people, int width) throws SQLException {
        try (PreparedStatement minds = db.prepareStatement("""
                    INSERT INTO colonist_minds(colonist_id, duty_gains, duty_learned, resting, duty_guilt_tick,
                        solidarity_guilt_tick, kept_meal_tick, action_name, building_id, source_cell,
                        destination_cell, units, resource_kind, choice_reason, repression_tick, substitution_cell,
                        identification_figure, identification_tick)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """);
                PreparedStatement memories = db.prepareStatement("""
                    INSERT INTO food_memories(colonist_id, memory_order, cell, seen_tick) VALUES (?,?,?,?)
                    """);
                PreparedStatement decisions = db.prepareStatement("""
                    INSERT INTO mind_decisions(colonist_id, category, decision_tick, conscious, preconscious,
                        unconscious, calculation, outcome) VALUES (?,?,?,?,?,?,?,?)
                    """)) {
            for (Colonist person : people) {
                MindState mind = person.mind();
                if (mind.equals(MindState.EMPTY)) continue;
                long id = person.id();
                Duty duty = mind.duty();
                minds.setLong(1, id);
                minds.setInt(2, duty.gains());
                minds.setBoolean(3, duty.learned());
                minds.setBoolean(4, duty.resting());
                minds.setLong(5, duty.guiltTick());
                minds.setLong(6, mind.solidarityGuiltTick());
                minds.setLong(7, mind.keptMealTick());
                ColonyTables.writeJob(minds, 8, duty.postponed(), width);
                Dynamics dynamics = mind.dynamics();
                minds.setLong(15, dynamics.repressionTick());
                var target = dynamics.substitutionTarget();
                minds.setObject(16, target == null ? null : ColonyTables.index(target, width));
                minds.setLong(17, dynamics.identificationFigure());
                minds.setLong(18, dynamics.identificationTick());
                minds.addBatch();
                int order = 0;
                for (FoodMemory memory : mind.food()) {
                    memories.setLong(1, id);
                    memories.setInt(2, order++);
                    memories.setInt(3, ColonyTables.index(memory.cell(), width));
                    memories.setLong(4, memory.seenTick());
                    memories.addBatch();
                }
                writeTrace(decisions, id, Decision.RATION, mind.ration());
                writeTrace(decisions, id, Decision.WORK, mind.work());
                writeTrace(decisions, id, Decision.REST, mind.rest());
            }
            minds.executeBatch();
            memories.executeBatch();
            decisions.executeBatch();
        }
    }

    private static void writeTrace(PreparedStatement row, long id, Decision category, Trace trace) throws SQLException {
        if (trace == null) return;
        row.setLong(1, id);
        row.setString(2, category.name());
        row.setLong(3, trace.tick());
        row.setString(4, trace.conscious());
        row.setString(5, trace.preconscious());
        row.setString(6, trace.unconscious());
        row.setString(7, trace.calculation());
        row.setString(8, trace.outcome());
        row.addBatch();
    }

    static Map<Long, MindState> read(Connection db, int width, int height, int schema) throws SQLException {
        Map<Long, List<FoodMemory>> memories = new HashMap<>();
        Map<Long, Map<Decision, Trace>> decisions = new HashMap<>();
        Map<Long, MindState> minds = new HashMap<>();
        try (Statement sql = db.createStatement()) {
            try (ResultSet rows = sql.executeQuery("SELECT * FROM food_memories ORDER BY memory_order")) {
                while (rows.next()) {
                    memories.computeIfAbsent(rows.getLong("colonist_id"), id -> new ArrayList<>())
                            .add(new FoodMemory(ColonyTables.cell(rows, "cell", width, height), rows.getLong("seen_tick")));
                }
            }
            try (ResultSet rows = sql.executeQuery("SELECT * FROM mind_decisions")) {
                while (rows.next()) {
                    decisions.computeIfAbsent(rows.getLong("colonist_id"), id -> new EnumMap<>(Decision.class))
                            .put(Decision.valueOf(rows.getString("category")), new Trace(rows.getLong("decision_tick"),
                                    rows.getString("conscious"), rows.getString("preconscious"),
                                    rows.getString("unconscious"), rows.getString("calculation"), rows.getString("outcome")));
                }
            }
            try (ResultSet rows = sql.executeQuery("SELECT * FROM colonist_minds")) {
                while (rows.next()) {
                    long id = rows.getLong("colonist_id");
                    String resource = rows.getString("resource_kind");
                    var job = ColonyTables.readJob(rows, width, height, resource == null ? null : Resource.valueOf(resource),
                            schema);
                    var duty = new Duty(rows.getInt("duty_gains"), job, rows.getBoolean("duty_learned"),
                            rows.getBoolean("resting"), rows.getLong("duty_guilt_tick"));
                    var traces = decisions.getOrDefault(id, Map.of());
                    Dynamics dynamics = schema < 14 ? Dynamics.EMPTY : new Dynamics(rows.getLong("repression_tick"),
                            ColonyTables.cell(rows, "substitution_cell", width, height),
                            rows.getLong("identification_figure"), rows.getLong("identification_tick"));
                    minds.put(id, new MindState(memories.getOrDefault(id, List.of()), duty,
                            rows.getLong("solidarity_guilt_tick"), rows.getLong("kept_meal_tick"),
                            traces.get(Decision.RATION), traces.get(Decision.WORK), traces.get(Decision.REST), dynamics));
                }
            }
        }
        return minds;
    }
}
