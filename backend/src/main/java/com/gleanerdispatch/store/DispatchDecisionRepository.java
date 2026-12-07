package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.dispatch.DispatchDecision;
import com.gleanerdispatch.dispatch.DispatchMode;
import com.gleanerdispatch.dispatch.DispatchOutcome;

/**
 * The {@code dispatch_decision} table: what the dispatcher decided in each pass. Rows are
 * only added, and old ones deleted by age.
 */
@Repository
public class DispatchDecisionRepository {

    private final JdbcClient jdbc;

    public DispatchDecisionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The number for the next dispatcher pass: one more than the highest stored. */
    public long nextTick() {
        return jdbc.sql("SELECT COALESCE(MAX(tick), 0) + 1 FROM dispatch_decision").query(Long.class).single();
    }

    public void insert(DispatchDecision decision) {
        jdbc.sql("""
                INSERT INTO dispatch_decision (tick, at, mode, task_id, task_title, executor_id, plan_id,
                    decision, reason, spendable_before, estimate_percent, run_id)
                VALUES (:tick, :at, :mode, :taskId, :taskTitle, :executorId, :planId,
                    :decision, :reason, :spendableBefore, :estimatePercent, :runId)
                """)
                .param("tick", decision.tick())
                .param("at", Times.format(decision.at()))
                .param("mode", EnumText.of(decision.mode()))
                .param("taskId", decision.taskId())
                .param("taskTitle", decision.taskTitle())
                .param("executorId", decision.executorId())
                .param("planId", decision.planId())
                .param("decision", EnumText.of(decision.decision()))
                .param("reason", decision.reason())
                .param("spendableBefore", decision.spendableBefore())
                .param("estimatePercent", decision.estimatePercent())
                .param("runId", decision.runId())
                .update();
    }

    /** The decisions of the newest pass, in the order they were made; empty before the first pass. */
    public List<DispatchDecision> findLatestTick() {
        return jdbc.sql("""
                SELECT * FROM dispatch_decision
                WHERE tick = (SELECT MAX(tick) FROM dispatch_decision)
                ORDER BY id
                """)
                .query(DispatchDecisionRepository::map)
                .list();
    }

    /**
     * Decisions, newest first.
     *
     * @param since only decisions made at or after this moment; null means all
     * @param runId only the decision that started this run; null means all
     */
    public List<DispatchDecision> find(Instant since, Long runId, int limit) {
        return jdbc.sql("""
                SELECT * FROM dispatch_decision
                WHERE (:since IS NULL OR at >= :since)
                  AND (:runId IS NULL OR run_id = :runId)
                ORDER BY id DESC LIMIT :limit
                """)
                .param("since", Times.format(since))
                .param("runId", runId)
                .param("limit", limit)
                .query(DispatchDecisionRepository::map)
                .list();
    }

    /** @return how many rows were deleted */
    public int deleteOlderThan(Instant cutoff) {
        return jdbc.sql("DELETE FROM dispatch_decision WHERE at < :cutoff")
                .param("cutoff", Times.format(cutoff))
                .update();
    }

    private static DispatchDecision map(ResultSet rs, int row) throws SQLException {
        return new DispatchDecision(
                rs.getLong("id"),
                rs.getLong("tick"),
                Times.parse(rs.getString("at")),
                DispatchMode.valueOf(rs.getString("mode").toUpperCase(Locale.ROOT)),
                rs.getString("task_id"),
                rs.getString("task_title"),
                rs.getString("executor_id"),
                rs.getString("plan_id"),
                DispatchOutcome.valueOf(rs.getString("decision").toUpperCase(Locale.ROOT)),
                rs.getString("reason"),
                nullableDouble(rs, "spendable_before"),
                nullableDouble(rs, "estimate_percent"),
                nullableLong(rs, "run_id"));
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }
}
