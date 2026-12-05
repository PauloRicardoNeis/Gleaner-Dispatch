package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.usage.UsageWindow;

@Repository
public class UsageWindowRepository {

    private final JdbcClient jdbc;

    public UsageWindowRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(UsageWindow window) {
        jdbc.sql("""
                INSERT INTO usage_window (id, plan_id, kind, length_minutes, limit_unit)
                VALUES (:id, :planId, :kind, :lengthMinutes, :limitUnit)
                ON CONFLICT (id) DO UPDATE SET
                    plan_id = excluded.plan_id,
                    kind = excluded.kind,
                    length_minutes = excluded.length_minutes,
                    limit_unit = excluded.limit_unit
                """)
                .param("id", window.id())
                .param("planId", window.planId())
                .param("kind", window.kind())
                .param("lengthMinutes", window.lengthMinutes())
                .param("limitUnit", window.limitUnit())
                .update();
    }

    public Optional<UsageWindow> findById(String id) {
        return jdbc.sql("SELECT * FROM usage_window WHERE id = :id")
                .param("id", id)
                .query(UsageWindowRepository::map)
                .optional();
    }

    public List<UsageWindow> findAll() {
        return jdbc.sql("SELECT * FROM usage_window ORDER BY id")
                .query(UsageWindowRepository::map)
                .list();
    }

    public List<UsageWindow> findByPlan(String planId) {
        return jdbc.sql("SELECT * FROM usage_window WHERE plan_id = :planId ORDER BY id")
                .param("planId", planId)
                .query(UsageWindowRepository::map)
                .list();
    }

    private static UsageWindow map(ResultSet rs, int row) throws SQLException {
        int length = rs.getInt("length_minutes");
        return new UsageWindow(
                rs.getString("id"),
                rs.getString("plan_id"),
                rs.getString("kind"),
                rs.wasNull() ? null : length,
                rs.getString("limit_unit"));
    }
}
