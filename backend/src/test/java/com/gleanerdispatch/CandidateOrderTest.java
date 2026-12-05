package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.backlog.CandidateOrder;
import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskSource;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;

/** The dispatch order rules on their own, without Spring or a database. */
class CandidateOrderTest {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final Duration PROMOTION = Duration.ofHours(48);

    @Test
    void ordersByTierThenRankThenAge() {
        List<Task> sorted = sort(
                task("evergreen", Tier.EVERGREEN, 1, null, 0),
                task("backlog-rank-20", Tier.BACKLOG, 20, null, 0),
                task("backlog-rank-5-newer", Tier.BACKLOG, 5, null, 60),
                task("backlog-rank-5-older", Tier.BACKLOG, 5, null, 0),
                task("scheduled-rank-50", Tier.SCHEDULED, 50, null, 0));

        assertThat(sorted).extracting(Task::id).containsExactly(
                "scheduled-rank-50", "backlog-rank-5-older", "backlog-rank-5-newer", "backlog-rank-20", "evergreen");
    }

    @Test
    void aNearDeadlineJumpsToTheFront() {
        List<Task> sorted = sort(
                task("far-deadline-rank-1", Tier.SCHEDULED, 1, NOW.plus(Duration.ofDays(10)), 0),
                task("no-deadline-rank-2", Tier.SCHEDULED, 2, null, 0),
                task("due-tomorrow-rank-90", Tier.SCHEDULED, 90, NOW.plus(Duration.ofHours(24)), 0),
                task("overdue-rank-99", Tier.SCHEDULED, 99, NOW.minus(Duration.ofHours(3)), 0),
                // A deadline only promotes scheduled tasks.
                task("backlog-due-tomorrow", Tier.BACKLOG, 1, NOW.plus(Duration.ofHours(24)), 0));

        assertThat(sorted).extracting(Task::id).containsExactly(
                "overdue-rank-99", "due-tomorrow-rank-90", "far-deadline-rank-1", "no-deadline-rank-2",
                "backlog-due-tomorrow");
    }

    @Test
    void evergreenIsDueOnlyAfterItsInterval() {
        Task never = evergreen(Duration.ofDays(7), null);
        Task yesterday = evergreen(Duration.ofDays(7), NOW.minus(Duration.ofDays(1)));
        Task lastWeek = evergreen(Duration.ofDays(7), NOW.minus(Duration.ofDays(7)));
        Task noInterval = evergreen(null, NOW.minus(Duration.ofMinutes(1)));

        assertThat(CandidateOrder.isDue(never, NOW)).isTrue();
        assertThat(CandidateOrder.isDue(yesterday, NOW)).isFalse();
        assertThat(CandidateOrder.isDue(lastWeek, NOW)).isTrue();
        assertThat(CandidateOrder.isDue(noInterval, NOW)).isTrue();
        assertThat(CandidateOrder.isDue(task("finite", Tier.BACKLOG, 1, null, 0), NOW)).isTrue();
    }

    private static List<Task> sort(Task... tasks) {
        return Stream.of(tasks).sorted(CandidateOrder.comparator(NOW, PROMOTION)).toList();
    }

    private static Task task(String id, Tier tier, int rank, Instant deadline, int createdMinutesAfterStart) {
        Instant created = Instant.parse("2026-11-01T00:00:00Z").plus(Duration.ofMinutes(createdMinutesAfterStart));
        return new Task(id, id, tier, rank, TaskKind.CHAT, "prompt", null, Delivery.FILE, new Task.Estimate(5, 30),
                "chat-default", null, false, true, deadline, null, null, TaskSource.YAML, id + ".yaml",
                TaskStatus.READY, null, created, created);
    }

    private static Task evergreen(Duration every, Instant lastRunAt) {
        Instant created = Instant.parse("2026-11-01T00:00:00Z");
        return new Task("evergreen", "evergreen", Tier.EVERGREEN, 1, TaskKind.CHAT, "prompt", null, Delivery.FILE,
                new Task.Estimate(5, 30), "chat-default", null, false, true, null, every, null, TaskSource.YAML,
                "evergreen.yaml", TaskStatus.READY, lastRunAt, created, created);
    }
}
