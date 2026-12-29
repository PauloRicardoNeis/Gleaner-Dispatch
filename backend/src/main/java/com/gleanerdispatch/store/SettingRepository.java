package com.gleanerdispatch.store;

import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The {@code setting} table: switches the owner flips while the app runs (dry run or live,
 * collectors on or off). A stored value wins over the starting value from application.yaml; a
 * key with no row has never been switched. What a key means belongs to whoever reads it:
 * dispatch.ModeSwitch and runner.collectors.CollectorSwitches.
 */
@Repository
public class SettingRepository {

    private final JdbcClient jdbc;

    public SettingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<String> find(String key) {
        return jdbc.sql("SELECT value FROM setting WHERE key = :key")
                .param("key", key)
                .query(String.class)
                .optional();
    }

    public void put(String key, String value, Instant at) {
        jdbc.sql("""
                INSERT INTO setting (key, value, changed_at) VALUES (:key, :value, :at)
                ON CONFLICT (key) DO UPDATE SET value = excluded.value, changed_at = excluded.changed_at
                """)
                .param("key", key)
                .param("value", value)
                .param("at", Times.format(at))
                .update();
    }
}
