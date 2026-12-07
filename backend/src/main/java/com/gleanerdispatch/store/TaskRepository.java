package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskDefinition;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskSource;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;

/**
 * The {@code task} table. Definition columns are overwritten from the YAML file on every sync;
 * status and last_run_at are only ever changed by the methods at the bottom of this class.
 * Rows are never deleted.
 */
@Repository
public class TaskRepository {

    /** Tier order for lists: scheduled, backlog, evergreen. */
    private static final String ORDER = """
            ORDER BY CASE tier WHEN 'scheduled' THEN 0 WHEN 'backlog' THEN 1 ELSE 2 END, rank, created_at, id
            """;

    private final JdbcClient jdbc;

    public TaskRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores a task seen for the first time. */
    public void insert(TaskDefinition task, TaskStatus status, Instant now) {
        definitionParams(jdbc.sql("""
                INSERT INTO task (id, title, tier, rank, kind, prompt, workspace_repo, workspace_base_branch,
                    delivery, estimate_cost_percent, max_minutes, route_id, parent_task_id, needs_review, enabled,
                    deadline, every, spawn_tier, spawn_route_id, spawn_needs_review, source, file,
                    status, created_at, updated_at)
                VALUES (:id, :title, :tier, :rank, :kind, :prompt, :workspaceRepo, :workspaceBaseBranch,
                    :delivery, :costPercent, :maxMinutes, :routeId, :parentTaskId, :needsReview, :enabled,
                    :deadline, :every, :spawnTier, :spawnRouteId, :spawnNeedsReview, :source, :file,
                    :status, :now, :now)
                """), task)
                .param("status", EnumText.of(status))
                .param("now", Times.format(now))
                .update();
    }

    /** Overwrites the definition columns of an existing task; status and last_run_at stay as they are. */
    public void updateDefinition(TaskDefinition task, Instant now) {
        definitionParams(jdbc.sql("""
                UPDATE task SET
                    title = :title, tier = :tier, rank = :rank, kind = :kind, prompt = :prompt,
                    workspace_repo = :workspaceRepo, workspace_base_branch = :workspaceBaseBranch,
                    delivery = :delivery, estimate_cost_percent = :costPercent, max_minutes = :maxMinutes,
                    route_id = :routeId, parent_task_id = :parentTaskId, needs_review = :needsReview,
                    enabled = :enabled, deadline = :deadline, every = :every, spawn_tier = :spawnTier,
                    spawn_route_id = :spawnRouteId, spawn_needs_review = :spawnNeedsReview, source = :source,
                    file = :file, updated_at = :now
                WHERE id = :id
                """), task)
                .param("now", Times.format(now))
                .update();
    }

    private static JdbcClient.StatementSpec definitionParams(JdbcClient.StatementSpec sql, TaskDefinition task) {
        Task.Workspace workspace = task.workspace();
        Task.Spawn spawn = task.spawn();
        return sql
                .param("id", task.id())
                .param("title", task.title())
                .param("tier", EnumText.of(task.tier()))
                .param("rank", task.rank())
                .param("kind", EnumText.of(task.kind()))
                .param("prompt", task.prompt())
                .param("workspaceRepo", workspace != null ? workspace.repo() : null)
                .param("workspaceBaseBranch", workspace != null ? workspace.baseBranch() : null)
                .param("delivery", EnumText.of(task.delivery()))
                .param("costPercent", task.estimate().costPercent())
                .param("maxMinutes", task.estimate().maxMinutes())
                .param("routeId", task.routeId())
                .param("parentTaskId", task.parentTaskId())
                .param("needsReview", task.needsReview() ? 1 : 0)
                .param("enabled", task.enabled() ? 1 : 0)
                .param("deadline", Times.format(task.deadline()))
                .param("every", task.every() != null ? task.every().toString() : null)
                .param("spawnTier", spawn != null ? EnumText.of(spawn.tier()) : null)
                .param("spawnRouteId", spawn != null ? spawn.routeId() : null)
                .param("spawnNeedsReview", spawn != null ? (spawn.needsReview() ? 1 : 0) : null)
                .param("source", EnumText.of(task.source()))
                .param("file", task.file());
    }

    public Optional<Task> findById(String id) {
        return jdbc.sql("SELECT * FROM task WHERE id = :id")
                .param("id", id)
                .query(TaskRepository::map)
                .optional();
    }

    /** Every task, removed ones included, in tier, rank and creation order. */
    public List<Task> findAll() {
        return jdbc.sql("SELECT * FROM task " + ORDER)
                .query(TaskRepository::map)
                .list();
    }

    /**
     * Tasks the dispatcher may consider: status ready, enabled, and on a route that still exists.
     * Deadline promotion and the evergreen interval are applied by the caller.
     */
    public List<Task> findDispatchable() {
        return jdbc.sql("""
                SELECT * FROM task
                WHERE status = 'ready' AND enabled = 1
                  AND route_id IN (SELECT id FROM route WHERE active = 1)
                """ + ORDER)
                .query(TaskRepository::map)
                .list();
    }

    /**
     * Moves a task to a new status, but only if it is in one of the {@code from} statuses now.
     *
     * @return false when the task does not exist or is in another status (nothing changed)
     */
    public boolean changeStatus(String id, Collection<TaskStatus> from, TaskStatus to, Instant now) {
        int changed = jdbc.sql("UPDATE task SET status = :to, updated_at = :now WHERE id = :id AND status IN (:from)")
                .param("to", EnumText.of(to))
                .param("now", Times.format(now))
                .param("id", id)
                .param("from", from.stream().map(EnumText::of).toList())
                .update();
        return changed == 1;
    }

    /**
     * Holds a task that is not running against being started, until the caller's transaction
     * ends. The statement changes nothing visible; what matters is that it writes. SQLite lets
     * one transaction write at a time, so a {@link #changeStatus} to {@code running} from
     * elsewhere waits until this transaction is over.
     *
     * @return false when the task does not exist or is running now
     */
    public boolean holdUnlessRunning(String id) {
        int held = jdbc.sql("UPDATE task SET updated_at = updated_at WHERE id = :id AND status <> 'running'")
                .param("id", id)
                .update();
        return held == 1;
    }

    /** Sets the status no matter what it was. Used by the YAML sync (removed, and back again). */
    public void setStatus(String id, TaskStatus status, Instant now) {
        jdbc.sql("UPDATE task SET status = :status, updated_at = :now WHERE id = :id")
                .param("status", EnumText.of(status))
                .param("now", Times.format(now))
                .param("id", id)
                .update();
    }

    public void setLastRunAt(String id, Instant lastRunAt, Instant now) {
        jdbc.sql("UPDATE task SET last_run_at = :lastRunAt, updated_at = :now WHERE id = :id")
                .param("lastRunAt", Times.format(lastRunAt))
                .param("now", Times.format(now))
                .param("id", id)
                .update();
    }

    private static Task map(ResultSet rs, int row) throws SQLException {
        String repo = rs.getString("workspace_repo");
        String every = rs.getString("every");
        String spawnTier = rs.getString("spawn_tier");
        return new Task(
                rs.getString("id"),
                rs.getString("title"),
                enumOf(Tier.class, rs.getString("tier")),
                rs.getInt("rank"),
                enumOf(TaskKind.class, rs.getString("kind")),
                rs.getString("prompt"),
                repo != null ? new Task.Workspace(repo, rs.getString("workspace_base_branch")) : null,
                enumOf(Delivery.class, rs.getString("delivery")),
                new Task.Estimate(rs.getDouble("estimate_cost_percent"), rs.getInt("max_minutes")),
                rs.getString("route_id"),
                rs.getString("parent_task_id"),
                rs.getInt("needs_review") == 1,
                rs.getInt("enabled") == 1,
                Times.parse(rs.getString("deadline")),
                every != null ? Duration.parse(every) : null,
                spawnTier != null
                        ? new Task.Spawn(enumOf(Tier.class, spawnTier), rs.getString("spawn_route_id"),
                                rs.getInt("spawn_needs_review") == 1)
                        : null,
                enumOf(TaskSource.class, rs.getString("source")),
                rs.getString("file"),
                enumOf(TaskStatus.class, rs.getString("status")),
                Times.parse(rs.getString("last_run_at")),
                Times.parse(rs.getString("created_at")),
                Times.parse(rs.getString("updated_at")));
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String text) {
        return Enum.valueOf(type, text.toUpperCase(Locale.ROOT));
    }
}
