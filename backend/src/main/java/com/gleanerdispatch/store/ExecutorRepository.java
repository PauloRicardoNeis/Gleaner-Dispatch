package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.ExecutorType;

/**
 * The {@code executor} table, a mirror of the {@code executors:} list in config/routes.yaml.
 * Rows are never deleted: an executor that leaves the file is switched to {@code active = 0}.
 */
@Repository
public class ExecutorRepository {

    private final JdbcClient jdbc;

    public ExecutorRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts or updates the executor and marks it active. */
    public void upsert(Executor executor) {
        jdbc.sql("""
                INSERT INTO executor (id, plan_id, type, location, skills, model, active)
                VALUES (:id, :planId, :type, :location, :skills, :model, 1)
                ON CONFLICT (id) DO UPDATE SET
                    plan_id = excluded.plan_id,
                    type = excluded.type,
                    location = excluded.location,
                    skills = excluded.skills,
                    model = excluded.model,
                    active = 1
                """)
                .param("id", executor.id())
                .param("planId", executor.planId())
                .param("type", EnumText.of(executor.type()))
                .param("location", executor.location())
                .param("skills", String.join(",", executor.skills()))
                .param("model", executor.model())
                .update();
    }

    public void deactivate(String id) {
        jdbc.sql("UPDATE executor SET active = 0 WHERE id = :id").param("id", id).update();
    }

    /** Active executors, by id. */
    public List<Executor> findActive() {
        return jdbc.sql("SELECT * FROM executor WHERE active = 1 ORDER BY id")
                .query(ExecutorRepository::map)
                .list();
    }

    /** The active executors of one route, in the order the route lists them. */
    public List<Executor> findByRoute(String routeId) {
        return jdbc.sql("""
                SELECT e.* FROM route_executor re
                JOIN executor e ON e.id = re.executor_id
                WHERE re.route_id = :routeId AND e.active = 1
                ORDER BY re.position
                """)
                .param("routeId", routeId)
                .query(ExecutorRepository::map)
                .list();
    }

    private static Executor map(ResultSet rs, int row) throws SQLException {
        String skills = rs.getString("skills");
        return new Executor(
                rs.getString("id"),
                rs.getString("plan_id"),
                ExecutorType.valueOf(rs.getString("type").toUpperCase(Locale.ROOT)),
                rs.getString("location"),
                skills.isEmpty() ? List.of() : Arrays.asList(skills.split(",")),
                rs.getString("model"));
    }
}
