package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The audit log: what the app did and what went wrong, newest last. */
@Repository
public class EventRepository {

    /**
     * One entry of the log.
     *
     * @param id      grows with every event, so "what happened since event N" is {@code id > N}
     * @param runId   the run it is about, if any
     * @param taskId  the task it is about, if any
     * @param actor   who asked for it ("desktop", "dashboard", "cli", "api"), or null when the app
     *                did it by itself
     */
    public record Event(long id, Instant at, String type, String message, Long runId, String taskId, String actor) {
    }

    /** What an event is about and who caused it; every part may be null. */
    public record Subject(Long runId, String taskId, String actor) {

        public static final Subject NONE = new Subject(null, null, null);

        public static Subject run(long runId, String taskId) {
            return new Subject(runId, taskId, null);
        }

        public static Subject task(String taskId) {
            return new Subject(null, taskId, null);
        }

        public static Subject by(String actor) {
            return new Subject(null, null, actor);
        }
    }

    private final JdbcClient jdbc;

    public EventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void append(Instant at, String type, String message) {
        append(at, type, message, Subject.NONE);
    }

    public void append(Instant at, String type, String message, Subject subject) {
        jdbc.sql("""
                INSERT INTO event (at, type, message, run_id, task_id, actor)
                VALUES (:at, :type, :message, :runId, :taskId, :actor)""")
                .param("at", Times.format(at))
                .param("type", type)
                .param("message", message)
                .param("runId", subject.runId())
                .param("taskId", subject.taskId())
                .param("actor", subject.actor())
                .update();
    }

    /** The newest events, newest first. */
    public List<Event> recent(int limit) {
        return jdbc.sql("SELECT * FROM event ORDER BY id DESC LIMIT :limit")
                .param("limit", limit)
                .query(EventRepository::map)
                .list();
    }

    /** The events after event {@code afterId}, oldest first: "what happened since event N". */
    public List<Event> after(long afterId, int limit) {
        return jdbc.sql("SELECT * FROM event WHERE id > :after ORDER BY id LIMIT :limit")
                .param("after", afterId)
                .param("limit", limit)
                .query(EventRepository::map)
                .list();
    }

    public Optional<Event> latestOfType(String type) {
        return jdbc.sql("SELECT * FROM event WHERE type = :type ORDER BY id DESC LIMIT 1")
                .param("type", type)
                .query(EventRepository::map)
                .optional();
    }

    private static Event map(ResultSet rs, int row) throws SQLException {
        long runId = rs.getLong("run_id");
        Long run = rs.wasNull() ? null : runId;
        return new Event(rs.getLong("id"), Times.parse(rs.getString("at")), rs.getString("type"),
                rs.getString("message"), run, rs.getString("task_id"), rs.getString("actor"));
    }
}
