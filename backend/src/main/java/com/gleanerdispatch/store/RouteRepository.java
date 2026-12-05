package com.gleanerdispatch.store;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The {@code route} and {@code route_executor} tables, a mirror of the {@code routes:} list in
 * config/routes.yaml. Rows are never deleted: a route that leaves the file is switched to
 * {@code active = 0}. The executors of a route are read with
 * {@link ExecutorRepository#findByRoute(String)}.
 */
@Repository
public class RouteRepository {

    /** A route without its executors. */
    public record RouteRow(String id, String name) {
    }

    private final JdbcClient jdbc;

    public RouteRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts or updates the route, marks it active and replaces its executor list. */
    public void upsert(String id, String name, List<String> executorIds) {
        jdbc.sql("""
                INSERT INTO route (id, name, active) VALUES (:id, :name, 1)
                ON CONFLICT (id) DO UPDATE SET name = excluded.name, active = 1
                """)
                .param("id", id)
                .param("name", name)
                .update();
        jdbc.sql("DELETE FROM route_executor WHERE route_id = :id").param("id", id).update();
        for (int position = 0; position < executorIds.size(); position++) {
            jdbc.sql("INSERT INTO route_executor (route_id, position, executor_id) VALUES (:id, :position, :executorId)")
                    .param("id", id)
                    .param("position", position)
                    .param("executorId", executorIds.get(position))
                    .update();
        }
    }

    public void deactivate(String id) {
        jdbc.sql("UPDATE route SET active = 0 WHERE id = :id").param("id", id).update();
    }

    /** Active routes, by id. */
    public List<RouteRow> findActive() {
        return jdbc.sql("SELECT id, name FROM route WHERE active = 1 ORDER BY id")
                .query((rs, row) -> new RouteRow(rs.getString("id"), rs.getString("name")))
                .list();
    }

    public Optional<RouteRow> findActiveById(String id) {
        return jdbc.sql("SELECT id, name FROM route WHERE active = 1 AND id = :id")
                .param("id", id)
                .query((rs, row) -> new RouteRow(rs.getString("id"), rs.getString("name")))
                .optional();
    }
}
