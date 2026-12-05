package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.dispatch.Pause;

/** The {@code pause} table: one row per active pause, scope {@code all} or a plan id. */
@Repository
public class PauseRepository {

    private final JdbcClient jdbc;

    public PauseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds the pause. If the scope is already paused, the first pause time stays and only the reason changes. */
    public void upsert(String scope, Instant pausedAt, String reason) {
        jdbc.sql("""
                INSERT INTO pause (scope, paused_at, reason) VALUES (:scope, :pausedAt, :reason)
                ON CONFLICT (scope) DO UPDATE SET reason = excluded.reason
                """)
                .param("scope", scope)
                .param("pausedAt", Times.format(pausedAt))
                .param("reason", reason)
                .update();
    }

    /** @return false when the scope was not paused */
    public boolean delete(String scope) {
        return jdbc.sql("DELETE FROM pause WHERE scope = :scope").param("scope", scope).update() > 0;
    }

    public Optional<Pause> find(String scope) {
        return jdbc.sql("SELECT * FROM pause WHERE scope = :scope")
                .param("scope", scope)
                .query(PauseRepository::map)
                .optional();
    }

    public List<Pause> findAll() {
        return jdbc.sql("SELECT * FROM pause ORDER BY scope").query(PauseRepository::map).list();
    }

    private static Pause map(ResultSet rs, int row) throws SQLException {
        return new Pause(rs.getString("scope"), Times.parse(rs.getString("paused_at")), rs.getString("reason"));
    }
}
