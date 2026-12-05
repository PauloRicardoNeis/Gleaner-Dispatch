package com.gleanerdispatch.store;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The audit log: what the app did and what went wrong, newest last. */
@Repository
public class EventRepository {

    public record Event(long id, Instant at, String type, String message) {
    }

    private final JdbcClient jdbc;

    public EventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void append(Instant at, String type, String message) {
        jdbc.sql("INSERT INTO event (at, type, message) VALUES (:at, :type, :message)")
                .param("at", Times.format(at))
                .param("type", type)
                .param("message", message)
                .update();
    }

    public List<Event> recent(int limit) {
        return jdbc.sql("SELECT * FROM event ORDER BY id DESC LIMIT :limit")
                .param("limit", limit)
                .query((rs, row) -> new Event(rs.getLong("id"), Times.parse(rs.getString("at")),
                        rs.getString("type"), rs.getString("message")))
                .list();
    }

    public Optional<Event> latestOfType(String type) {
        return jdbc.sql("SELECT * FROM event WHERE type = :type ORDER BY id DESC LIMIT 1")
                .param("type", type)
                .query((rs, row) -> new Event(rs.getLong("id"), Times.parse(rs.getString("at")),
                        rs.getString("type"), rs.getString("message")))
                .optional();
    }
}
