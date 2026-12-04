package com.colonystories.persistence;

import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.RationDecision;
import com.colonystories.simulation.ScarcityMemory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ScarcityTables {
    private ScarcityTables() {}

    record Histories(Map<Long, List<Long>> hunger, Map<Long, Map<Long, Integer>> shares,
            Map<Long, RationDecision> decisions) {
        static final Histories EMPTY = new Histories(Map.of(), Map.of(), Map.of());

        ScarcityMemory forColonist(long id, int generosityAdjustment) {
            return new ScarcityMemory(hunger.getOrDefault(id, List.of()), shares.getOrDefault(id, Map.of()),
                    decisions.get(id), generosityAdjustment);
        }
    }

    static void create(Statement sql) throws SQLException {
        sql.execute("""
                CREATE TABLE IF NOT EXISTS hunger_memories (
                  colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
                  episode_tick BIGINT NOT NULL, PRIMARY KEY (colonist_id, episode_tick))
                """);
        sql.execute("""
                CREATE TABLE IF NOT EXISTS ration_shares_received (
                  colonist_id BIGINT NOT NULL REFERENCES colonists(id) ON DELETE CASCADE,
                  giver_id BIGINT NOT NULL, shares INTEGER NOT NULL CHECK (shares > 0),
                  PRIMARY KEY (colonist_id, giver_id))
                """);
        sql.execute("""
                CREATE TABLE IF NOT EXISTS ration_decisions (
                  colonist_id BIGINT PRIMARY KEY REFERENCES colonists(id) ON DELETE CASCADE,
                  decision_tick BIGINT NOT NULL, other_id BIGINT NOT NULL, ration_cell INTEGER NOT NULL,
                  status_name VARCHAR NOT NULL, predisposition INTEGER NOT NULL, sharing_bonus INTEGER NOT NULL,
                  reciprocity_bonus INTEGER NOT NULL, other_hungrier BOOLEAN NOT NULL, hunger_penalty INTEGER NOT NULL,
                  urgent BOOLEAN NOT NULL)
                """);
        sql.execute("ALTER TABLE ration_decisions ADD COLUMN IF NOT EXISTS generosity INTEGER");
    }

    static void write(Connection db, List<Colonist> people, int width) throws SQLException {
        try (PreparedStatement hunger = db.prepareStatement("""
                    INSERT INTO hunger_memories(colonist_id, episode_tick) VALUES (?,?)
                    """);
                PreparedStatement shares = db.prepareStatement("""
                    INSERT INTO ration_shares_received(colonist_id, giver_id, shares) VALUES (?,?,?)
                    """);
                PreparedStatement decisions = db.prepareStatement("""
                    INSERT INTO ration_decisions(colonist_id, decision_tick, other_id, ration_cell, status_name,
                        predisposition, sharing_bonus, reciprocity_bonus, other_hungrier, hunger_penalty, urgent, generosity)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    """)) {
            for (Colonist person : people) {
                for (long tick : person.scarcity().maximumHungerTicks()) {
                    hunger.setLong(1, person.id());
                    hunger.setLong(2, tick);
                    hunger.addBatch();
                }
                for (var share : person.scarcity().sharesReceived().entrySet()) {
                    shares.setLong(1, person.id());
                    shares.setLong(2, share.getKey());
                    shares.setInt(3, share.getValue());
                    shares.addBatch();
                }
                RationDecision decision = person.scarcity().lastDecision();
                if (decision == null) continue;
                decisions.setLong(1, person.id());
                decisions.setLong(2, decision.tick());
                decisions.setLong(3, decision.otherId());
                decisions.setInt(4, ColonyTables.index(decision.ration(), width));
                decisions.setString(5, decision.status().name());
                decisions.setInt(6, decision.predisposition());
                decisions.setInt(7, decision.sharingBonus());
                decisions.setInt(8, decision.reciprocityBonus());
                decisions.setBoolean(9, decision.otherHungrier());
                decisions.setInt(10, decision.hungerPenalty());
                decisions.setBoolean(11, decision.urgent());
                decisions.setInt(12, decision.generosity());
                decisions.addBatch();
            }
            hunger.executeBatch();
            shares.executeBatch();
            decisions.executeBatch();
        }
    }

    static Histories read(Connection db, int width, int height, int schema) throws SQLException {
        Map<Long, List<Long>> hunger = new HashMap<>();
        Map<Long, Map<Long, Integer>> shares = new HashMap<>();
        Map<Long, RationDecision> decisions = new HashMap<>();
        try (Statement sql = db.createStatement()) {
            try (ResultSet rows = sql.executeQuery("SELECT * FROM hunger_memories ORDER BY episode_tick")) {
                while (rows.next()) {
                    hunger.computeIfAbsent(rows.getLong("colonist_id"), id -> new ArrayList<>())
                            .add(rows.getLong("episode_tick"));
                }
            }
            try (ResultSet rows = sql.executeQuery("SELECT * FROM ration_shares_received")) {
                while (rows.next()) {
                    shares.computeIfAbsent(rows.getLong("colonist_id"), id -> new HashMap<>())
                            .put(rows.getLong("giver_id"), rows.getInt("shares"));
                }
            }
            try (ResultSet rows = sql.executeQuery("SELECT * FROM ration_decisions")) {
                while (rows.next()) {
                    int predisposition = rows.getInt("predisposition");
                    int generosity = schema < 9 ? predisposition : ColonyTables.requiredInt(rows, "generosity");
                    decisions.put(rows.getLong("colonist_id"), new RationDecision(
                            rows.getLong("decision_tick"), rows.getLong("other_id"),
                            ColonyTables.cell(rows, "ration_cell", width, height),
                            RationDecision.Status.valueOf(rows.getString("status_name")),
                            predisposition, generosity, rows.getInt("sharing_bonus"),
                            rows.getInt("reciprocity_bonus"), rows.getBoolean("other_hungrier"),
                            rows.getInt("hunger_penalty"), rows.getBoolean("urgent")));
                }
            }
        }
        return new Histories(hunger, shares, decisions);
    }
}
