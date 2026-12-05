package com.gleanerdispatch.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskSource;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;
import com.gleanerdispatch.dispatch.DispatchDecider.Choice;

/** The dispatch rules on their own, without Spring or a database. */
class DispatchDeciderTest {

    private static final Executor CLAUDE = new Executor("claude-code-local", "claude-max", ExecutorType.CLAUDE_CODE,
            "local", List.of("code", "chat"), null);
    private static final Executor CODEX = new Executor("codex-local", "chatgpt-plus", ExecutorType.CODEX,
            "local", List.of("code"), null);

    private static final Map<String, List<Executor>> ROUTES = Map.of(
            "code-default", List.of(CLAUDE, CODEX),
            "chat-default", List.of(CLAUDE),
            "empty", List.of());

    @Test
    void theSpecExampleReleasesTheSixPercentTaskThenTheThreePercentOne() {
        // Friday 18:00 in the spec: 9% is spendable on Claude.
        List<Task> candidates = List.of(
                task("tests-repo-x", Tier.BACKLOG, TaskKind.CODE, 6, "chat-default"),
                task("big-refactor", Tier.BACKLOG, TaskKind.CODE, 12, "chat-default"),
                task("evergreen-review", Tier.EVERGREEN, TaskKind.CHAT, 3, "chat-default"),
                task("evergreen-docs", Tier.EVERGREEN, TaskKind.CHAT, 2, "chat-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES, Map.of("claude-max", 9.0), Set.of(), Set.of(), false);

        assertThat(chosen(choices)).containsExactly("tests-repo-x -> claude-code-local", "evergreen-review -> claude-code-local");
        assertThat(choices.get(0).spendableBefore()).isEqualTo(9.0);
        assertThat(choices.get(1).reason()).isEqualTo("claude-code-local: plan claude-max has 3% spendable, the task needs 12%");
        // The 6% task took its share, so the review sees 3% and takes all of it.
        assertThat(choices.get(2).spendableBefore()).isEqualTo(3.0);
        assertThat(choices.get(3).reason()).isEqualTo("claude-code-local: plan claude-max has 0% spendable, the task needs 2%");
    }

    @Test
    void withOneRunPerPlanTheSecondTaskWaitsForTheNextTick() {
        List<Task> candidates = List.of(
                task("tests-repo-x", Tier.BACKLOG, TaskKind.CODE, 6, "chat-default"),
                task("evergreen-review", Tier.EVERGREEN, TaskKind.CHAT, 3, "chat-default"));

        List<Choice> first = DispatchDecider.decide(candidates, ROUTES, Map.of("claude-max", 9.0), Set.of(), Set.of(), true);
        assertThat(chosen(first)).containsExactly("tests-repo-x -> claude-code-local");
        assertThat(first.get(1).reason())
                .isEqualTo("claude-code-local: plan claude-max was already given a task in this tick (one run per plan)");

        // Next tick: the first task has run and used its 6%, so 3% is left for the review.
        List<Choice> second = DispatchDecider.decide(candidates.subList(1, 2), ROUTES, Map.of("claude-max", 3.0),
                Set.of(), Set.of(), true);
        assertThat(chosen(second)).containsExactly("evergreen-review -> claude-code-local");
    }

    @Test
    void tasksAreTakenInTheGivenOrder() {
        // Both fit alone, only one fits: the one that comes first (the higher tier) gets the room.
        List<Task> candidates = List.of(
                task("scheduled", Tier.SCHEDULED, TaskKind.CHAT, 5, "chat-default"),
                task("backlog", Tier.BACKLOG, TaskKind.CHAT, 5, "chat-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES, Map.of("claude-max", 8.0), Set.of(), Set.of(), false);

        assertThat(choices).extracting(choice -> choice.task().id()).containsExactly("scheduled", "backlog");
        assertThat(chosen(choices)).containsExactly("scheduled -> claude-code-local");
        assertThat(choices.get(1).chosen()).isFalse();
        assertThat(choices.get(1).reason()).contains("has 3% spendable, the task needs 5%");
    }

    @Test
    void theFirstExecutorWithRoomWins() {
        List<Task> candidates = List.of(task("tests", Tier.BACKLOG, TaskKind.CODE, 6, "code-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES,
                Map.of("claude-max", 20.0, "chatgpt-plus", 50.0), Set.of(), Set.of(), true);

        assertThat(chosen(choices)).containsExactly("tests -> claude-code-local");
        assertThat(choices.get(0).reason()).isEqualTo("first executor in route 'code-default'");
    }

    @Test
    void fallsBackToTheSecondExecutorWhenTheFirstHasNoRoom() {
        List<Task> candidates = List.of(task("tests", Tier.BACKLOG, TaskKind.CODE, 6, "code-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES,
                Map.of("claude-max", 4.0, "chatgpt-plus", 50.0), Set.of(), Set.of(), true);

        assertThat(chosen(choices)).containsExactly("tests -> codex-local");
        assertThat(choices.get(0).spendableBefore()).isEqualTo(50.0);
        assertThat(choices.get(0).reason()).isEqualTo("first executor in route 'code-default' with room "
                + "(claude-code-local: plan claude-max has 4% spendable, the task needs 6%)");
    }

    @Test
    void twoTasksCannotClaimTheSameSpareCapacity() {
        // 10% on Claude: the first 6% task takes it, the second 6% task no longer fits there and moves on to Codex.
        List<Task> candidates = List.of(
                task("first", Tier.BACKLOG, TaskKind.CODE, 6, "code-default"),
                task("second", Tier.BACKLOG, TaskKind.CODE, 6, "code-default"),
                task("third", Tier.BACKLOG, TaskKind.CODE, 6, "code-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES,
                Map.of("claude-max", 10.0, "chatgpt-plus", 7.0), Set.of(), Set.of(), false);

        assertThat(chosen(choices)).containsExactly("first -> claude-code-local", "second -> codex-local");
        assertThat(choices.get(2).reason()).isEqualTo(
                "claude-code-local: plan claude-max has 4% spendable, the task needs 6%; "
                        + "codex-local: plan chatgpt-plus has 1% spendable, the task needs 6%");
    }

    @Test
    void aPausedPlanGetsNothing() {
        List<Task> candidates = List.of(
                task("code", Tier.BACKLOG, TaskKind.CODE, 6, "code-default"),
                task("chat", Tier.BACKLOG, TaskKind.CHAT, 2, "chat-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES,
                Map.of("claude-max", 50.0, "chatgpt-plus", 50.0), Set.of("claude-max"), Set.of(), true);

        // The code task moves on to Codex; the chat task has nowhere else to go.
        assertThat(chosen(choices)).containsExactly("code -> codex-local");
        assertThat(choices.get(1).reason()).isEqualTo("claude-code-local: plan claude-max is paused");
    }

    @Test
    void aBusyPlanGetsNothing() {
        List<Task> candidates = List.of(
                task("code", Tier.BACKLOG, TaskKind.CODE, 6, "code-default"),
                task("chat", Tier.BACKLOG, TaskKind.CHAT, 2, "chat-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES,
                Map.of("claude-max", 50.0, "chatgpt-plus", 50.0), Set.of(), Set.of("claude-max"), true);

        assertThat(chosen(choices)).containsExactly("code -> codex-local");
        assertThat(choices.get(1).reason()).isEqualTo("claude-code-local: plan claude-max already has a run in progress");
    }

    @Test
    void anExecutorOnlyTakesKindsItCanDo() {
        // Codex is listed first here but only does code.
        Map<String, List<Executor>> routes = Map.of("mixed", List.of(CODEX, CLAUDE));
        List<Task> candidates = List.of(task("chat", Tier.BACKLOG, TaskKind.CHAT, 2, "mixed"));

        List<Choice> choices = DispatchDecider.decide(candidates, routes,
                Map.of("claude-max", 50.0, "chatgpt-plus", 50.0), Set.of(), Set.of(), true);

        assertThat(chosen(choices)).containsExactly("chat -> claude-code-local");
        assertThat(choices.get(0).reason()).contains("codex-local: cannot do chat tasks");
    }

    @Test
    void aTaskThatFitsNowhereIsSkippedAndASmallerLaterOneStillRuns() {
        List<Task> candidates = List.of(
                task("huge", Tier.SCHEDULED, TaskKind.CODE, 40, "code-default"),
                task("small", Tier.EVERGREEN, TaskKind.CODE, 2, "code-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES,
                Map.of("claude-max", 5.0, "chatgpt-plus", 0.0), Set.of(), Set.of(), true);

        assertThat(choices.get(0).chosen()).isFalse();
        assertThat(choices.get(0).executor()).isNull();
        assertThat(choices.get(0).spendableBefore()).isNull();
        assertThat(chosen(choices)).containsExactly("small -> claude-code-local");
    }

    @Test
    void missingRoutesBudgetsAndExecutorsAreSkippedWithAReason() {
        List<Task> candidates = List.of(
                task("no-route", Tier.BACKLOG, TaskKind.CODE, 1, "gone"),
                task("empty-route", Tier.BACKLOG, TaskKind.CODE, 1, "empty"),
                task("no-budget", Tier.BACKLOG, TaskKind.CHAT, 1, "chat-default"));

        List<Choice> choices = DispatchDecider.decide(candidates, ROUTES, Map.of(), Set.of(), Set.of(), true);

        assertThat(chosen(choices)).isEmpty();
        assertThat(choices).extracting(Choice::reason).containsExactly(
                "route 'gone' does not exist",
                "route 'empty' has no executors",
                "claude-code-local: plan claude-max has 0% spendable, the task needs 1%");
    }

    private static List<String> chosen(List<Choice> choices) {
        return choices.stream().filter(Choice::chosen)
                .map(choice -> choice.task().id() + " -> " + choice.executor().id())
                .toList();
    }

    private static Task task(String id, Tier tier, TaskKind kind, double costPercent, String routeId) {
        Instant created = Instant.parse("2026-11-01T00:00:00Z");
        return new Task(id, id, tier, 100, kind, "prompt", null, Delivery.FILE, new Task.Estimate(costPercent, 30),
                routeId, null, false, true, null, null, null, TaskSource.YAML, id + ".yaml",
                TaskStatus.READY, null, created, created);
    }
}
