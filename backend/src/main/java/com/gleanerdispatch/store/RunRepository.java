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
import com.gleanerdispatch.dispatch.Run;
import com.gleanerdispatch.dispatch.Run.WindowUsage;
import com.gleanerdispatch.runner.RunStatus;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code run} table: one row per attempt to do a task. Rows are never deleted. The two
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
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO run (task_id, executor_id, plan_id, status, created_at, usage_before, prompt)
                VALUES (:taskId, :executorId, :planId, 'queued', :createdAt, :usageBefore, :prompt)
                """)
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
     * @return false when the run does not exist or was already closed (nothing changed)
     */
    public boolean finish(long id, RunStatus status, Instant endedAt, List<WindowUsage> usageAfter, String message,
            String resultLink, String branch, Integer exitCode) {
        int changed = jdbc.sql("""
                UPDATE run SET status = :status, ended_at = :endedAt, usage_after = :usageAfter, message = :message,
                    result_link = :resultLink, branch = :branch, exit_code = :exitCode
                WHERE id = :id AND status IN ('queued', 'running')
                """)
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
                rs.getString("prompt"));
    }

    private List<WindowUsage> usage(String text) {
        return text == null ? null : json.readValue(text, USAGE_LIST);
    }
}
