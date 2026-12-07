package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.dispatch.Run;
import com.gleanerdispatch.dispatch.Run.WindowUsage;
import com.gleanerdispatch.dispatch.RunTrigger;
import com.gleanerdispatch.forecast.RunInterval;
import com.gleanerdispatch.runner.RunStatus;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code run} table: one row per attempt to do a task. Rows are never deleted. Besides
 * the outcome each row keeps what the run was expected to cost and what it really cost; the
 * dispatcher learns its estimates from those, and the forecast leaves the runs' time out of
 * the owner's baseline. The two
 * usage columns hold a small JSON list (one entry per window of the plan), because the number
 * of windows differs per plan and nothing queries inside them.
 */
@Repository
public class RunRepository {

    private static final TypeReference<List<WindowUsage>> USAGE_LIST = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public RunRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Stores a new run with status {@code queued} and returns its id. */
    public long insert(String taskId, String executorId, String planId, Instant createdAt,
            List<WindowUsage> usageBefore, String prompt) {
        return insert(taskId, executorId, planId, createdAt, usageBefore, prompt, null, null, null);
    }

    /**
     * Stores a new run with status {@code queued} and returns its id.
     *
     * @param estimatePercent what the run is expected to cost, in percent of {@code costWindowId}
     * @param costWindowId    the plan's longest window, or null when no window has a known length
     */
    public long insert(String taskId, String executorId, String planId, Instant createdAt,
            List<WindowUsage> usageBefore, String prompt, Double estimatePercent, String costWindowId,
            RunTrigger trigger) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO run (task_id, executor_id, plan_id, status, created_at, usage_before, prompt,
                    estimate_percent, cost_window_id, trigger)
                VALUES (:taskId, :executorId, :planId, 'queued', :createdAt, :usageBefore, :prompt,
                    :estimatePercent, :costWindowId, :trigger)
                """)
                .param("trigger", EnumText.of(trigger))
                .param("estimatePercent", estimatePercent)
                .param("costWindowId", costWindowId)
                .param("taskId", taskId)
                .param("executorId", executorId)
                .param("planId", planId)
                .param("createdAt", Times.format(createdAt))
                .param("usageBefore", json.writeValueAsString(usageBefore))
                .param("prompt", prompt)
                .update(keys);
        return keys.getKey().longValue();
    }

    /** Where the run will work. Set right after the insert, because the paths contain the new id. */
    public void setWorkplace(long id, String branch, String worktreePath, String transcriptPath) {
        jdbc.sql("""
                UPDATE run SET branch = :branch, worktree_path = :worktreePath, transcript_path = :transcriptPath
                WHERE id = :id
                """)
                .param("branch", branch)
                .param("worktreePath", worktreePath)
                .param("transcriptPath", transcriptPath)
                .param("id", id)
                .update();
    }

    /** {@code queued} to {@code running}. Does nothing when the run is in another status. */
    public void markRunning(long id, Instant startedAt) {
        jdbc.sql("UPDATE run SET status = 'running', started_at = :startedAt WHERE id = :id AND status = 'queued'")
                .param("startedAt", Times.format(startedAt))
                .param("id", id)
                .update();
    }

    /**
     * Closes an active run with its outcome.
     *
     * @param actualCostPercent the measured rise of the run's cost window, or null when unknown
     * @return false when the run does not exist or was already closed (nothing changed)
     */
    public boolean finish(long id, RunStatus status, Instant endedAt, List<WindowUsage> usageAfter, String message,
            String resultLink, String branch, Integer exitCode, Double actualCostPercent) {
        int changed = jdbc.sql("""
                UPDATE run SET status = :status, ended_at = :endedAt, usage_after = :usageAfter, message = :message,
                    result_link = :resultLink, branch = :branch, exit_code = :exitCode,
                    actual_cost_percent = :actualCostPercent
                WHERE id = :id AND status IN ('queued', 'running')
                """)
                .param("actualCostPercent", actualCostPercent)
                .param("status", EnumText.of(status))
                .param("endedAt", Times.format(endedAt))
                .param("usageAfter", json.writeValueAsString(usageAfter))
                .param("message", message)
                .param("resultLink", resultLink)
                .param("branch", branch)
                .param("exitCode", exitCode)
                .param("id", id)
                .update();
        return changed == 1;
    }

    public Optional<Run> findById(long id) {
        return jdbc.sql("SELECT * FROM run WHERE id = :id")
                .param("id", id)
                .query(this::map)
                .optional();
    }

    /** Newest first. */
    public List<Run> findRecent(int limit) {
        return jdbc.sql("SELECT * FROM run ORDER BY id DESC LIMIT :limit")
                .param("limit", limit)
                .query(this::map)
                .list();
    }

    /** Runs that are queued or running, oldest first. */
    public List<Run> findActive() {
        return jdbc.sql("SELECT * FROM run WHERE status IN ('queued', 'running') ORDER BY id")
                .query(this::map)
                .list();
    }

    /** Runs on one plan that are queued or running. */
    public List<Run> findActiveByPlan(String planId) {
        return jdbc.sql("SELECT * FROM run WHERE plan_id = :planId AND status IN ('queued', 'running') ORDER BY id")
                .param("planId", planId)
                .query(this::map)
                .list();
    }

    /**
     * When the app's own runs occupied a plan: every run that was still going at or after
     * {@code since}, oldest first. The forecast uses this to keep its own work out of the
     * owner's baseline.
     */
    public List<RunInterval> findIntervalsByPlan(String planId, Instant since) {
        return jdbc.sql("""
                SELECT created_at, ended_at FROM run
                WHERE plan_id = :planId AND (ended_at IS NULL OR ended_at >= :since)
                ORDER BY id
                """)
                .param("planId", planId)
                .param("since", Times.format(since))
                .query((rs, row) -> new RunInterval(Times.parse(rs.getString("created_at")),
                        Times.parse(rs.getString("ended_at"))))
                .list();
    }

    /**
     * The measured costs of the latest successful runs of one task, newest first. Runs whose
     * cost could not be measured are left out.
     */
    public List<Double> findActualCostsOfTask(String taskId, int limit) {
        return jdbc.sql("""
                SELECT actual_cost_percent FROM run
                WHERE task_id = :taskId AND status = 'succeeded' AND actual_cost_percent IS NOT NULL
                ORDER BY id DESC LIMIT :limit
                """)
                .param("taskId", taskId)
                .param("limit", limit)
                .query(Double.class)
                .list();
    }

    /**
     * The measured costs of the latest successful runs of one-off tasks (not evergreen
     * templates) of one kind on one route, newest first.
     */
    public List<Double> findActualCostsOfKindAndRoute(TaskKind kind, String routeId, int limit) {
        return jdbc.sql("""
                SELECT run.actual_cost_percent FROM run JOIN task ON task.id = run.task_id
                WHERE task.kind = :kind AND task.route_id = :routeId AND task.tier <> 'evergreen'
                  AND run.status = 'succeeded' AND run.actual_cost_percent IS NOT NULL
                ORDER BY run.id DESC LIMIT :limit
                """)
                .param("kind", EnumText.of(kind))
                .param("routeId", routeId)
                .param("limit", limit)
                .query(Double.class)
                .list();
    }

    private Run map(ResultSet rs, int row) throws SQLException {
        int exitCode = rs.getInt("exit_code");
        Integer exitCodeOrNull = rs.wasNull() ? null : exitCode;
        return new Run(
                rs.getLong("id"),
                rs.getString("task_id"),
                rs.getString("executor_id"),
                rs.getString("plan_id"),
                RunStatus.valueOf(rs.getString("status").toUpperCase(Locale.ROOT)),
                Times.parse(rs.getString("created_at")),
                Times.parse(rs.getString("started_at")),
                Times.parse(rs.getString("ended_at")),
                usage(rs.getString("usage_before")),
                usage(rs.getString("usage_after")),
                rs.getString("message"),
                rs.getString("result_link"),
                rs.getString("branch"),
                rs.getString("worktree_path"),
                rs.getString("transcript_path"),
                exitCodeOrNull,
                rs.getString("prompt"),
                nullableDouble(rs, "estimate_percent"),
                nullableDouble(rs, "actual_cost_percent"),
                rs.getString("cost_window_id"),
                trigger(rs.getString("trigger")));
    }

    private static RunTrigger trigger(String text) {
        return text == null ? null : RunTrigger.valueOf(text.toUpperCase(Locale.ROOT));
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }

    private List<WindowUsage> usage(String text) {
        return text == null ? null : json.readValue(text, USAGE_LIST);
    }
}
