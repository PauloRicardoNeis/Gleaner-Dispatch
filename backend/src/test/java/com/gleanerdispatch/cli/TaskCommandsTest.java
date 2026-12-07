package com.gleanerdispatch.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;

/** The backlog commands against a fake backend: the request each one sends and what it prints. */
class TaskCommandsTest {

    private static final String TASK = """
            {"id": "tests-billing", "title": "Write unit tests for billing", "tier": "BACKLOG", "rank": 20, "kind": "CODE",
             "prompt": "Add JUnit tests.\\nDo not change production code.\\n",
             "workspace": {"repo": "~/code/my-app", "baseBranch": "main"}, "delivery": "PULL_REQUEST",
             "estimate": {"costPercent": 6.0, "maxMinutes": 45}, "routeId": "code-default", "parentTaskId": null,
             "needsReview": true, "enabled": true, "deadline": null, "every": null, "spawn": null, "source": "API",
             "file": "tests-billing.yaml", "status": "%s", "lastRunAt": null,
             "createdAt": "2026-11-30T10:00:00Z", "updatedAt": "2026-11-30T11:00:00Z"}
            """;

    private final FakeBackend backend = new FakeBackend();

    @AfterEach
    void stop() {
        backend.close();
    }

    @Test
    void tasksListsTheBacklogAsATable() {
        backend.on("GET /api/tasks", """
                [%s,
                 {"id": "coverage", "title": "Analyse coverage", "tier": "EVERGREEN", "rank": 100, "kind": "CHAT",
                  "estimate": {"costPercent": 2.5, "maxMinutes": 30}, "routeId": "chat-default", "enabled": false,
                  "every": "PT168H", "status": "READY"}]
                """.formatted(TASK.formatted("NEEDS_REVIEW")));

        FakeBackend.Result result = backend.run("tasks");

        assertThat(result.exitCode()).isZero();
        assertThat(backend.onlyRequest().method()).isEqualTo("GET");
        assertThat(backend.onlyRequest().target()).isEqualTo("/api/tasks");
        assertThat(result.out()).isEqualTo("""
                ID             STATUS            TIER       RANK  KIND  COST  ROUTE         TITLE
                tests-billing  needs_review      backlog    20    code  6%    code-default  Write unit tests for billing
                coverage       ready (disabled)  evergreen  100   chat  2.5%  chat-default  Analyse coverage
                """);
    }

    @Test
    void tasksPassesTheFiltersOn() {
        backend.on("GET /api/tasks", "[]");

        FakeBackend.Result result = backend.run("tasks", "--status", "needs_review", "--tier=backlog");

        assertThat(backend.onlyRequest().target()).isEqualTo("/api/tasks?status=needs_review&tier=backlog");
        assertThat(result.out()).isEqualTo("No tasks match.\n");
    }

    @Test
    void taskShowsEveryFieldThatHasAValue() {
        backend.on("GET /api/tasks/tests-billing", TASK.formatted("READY"));

        FakeBackend.Result result = backend.run("task", "tests-billing");

        assertThat(result.exitCode()).isZero();
        assertThat(result.out()).isEqualTo("""
                Id:           tests-billing
                Title:        Write unit tests for billing
                Tier:         backlog
                Rank:         20
                Kind:         code
                Prompt:
                  Add JUnit tests.
                  Do not change production code.
                Workspace:
                  Repo:        ~/code/my-app
                  Base branch: main
                Delivery:     pull_request
                Estimate:
                  Cost percent: 6
                  Max minutes:  45
                Route id:     code-default
                Needs review: yes
                Enabled:      yes
                Source:       api
                File:         tests-billing.yaml
                Status:       ready
                Created at:   2026-11-30 11:00 (2 h ago)
                Updated at:   2026-11-30 12:00 (1 h ago)
                """);
    }

    @Test
    void addTaskSendsEveryOptionInTheShapeTheApiExpects(@TempDir Path folder) throws Exception {
        Path promptFile = folder.resolve("prompt.txt");
        Files.writeString(promptFile, "Find out why LoginTest fails.\nReport back.\n");
        backend.on("POST /api/tasks", 201, TASK.formatted("NEEDS_REVIEW"));

        FakeBackend.Result result = backend.run("add-task", "--title", "Fix the flaky login test", "--kind", "code",
                "--prompt-file", promptFile.toString(), "--tier", "scheduled", "--rank", "30", "--repo", "~/code/my-app",
                "--base-branch", "develop", "--delivery", "pull_request", "--cost", "4.5", "--max-minutes", "40",
                "--route", "code-default", "--every", "7d", "--deadline", "2026-12-15", "--no-review", "--id", "flaky-login");

        assertThat(result.err()).isEmpty();
        assertThat(result.exitCode()).isZero();
        FakeBackend.Request request = backend.onlyRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.target()).isEqualTo("/api/tasks");
        assertThat(request.contentType()).isEqualTo("application/json");
        JsonNode expected = ApiClient.parse("""
                {"id": "flaky-login", "title": "Fix the flaky login test", "kind": "code",
                 "prompt": "Find out why LoginTest fails.\\nReport back.\\n", "tier": "scheduled", "rank": 30,
                 "workspace": {"repo": "~/code/my-app", "baseBranch": "develop"}, "delivery": "pull_request",
                 "estimate": {"costPercent": 4.5, "maxMinutes": 40}, "routeId": "code-default",
                 "deadline": "2026-12-15T00:00:00Z", "every": "7d", "needsReview": false}
                """);
        assertThat(ApiClient.parse(request.body())).isEqualTo(expected);
        assertThat(result.out())
                .isEqualTo("Added task tests-billing (needs_review). Approve it with: gleaner approve tests-billing\n");
    }

    @Test
    void addTaskSendsOnlyWhatWasTyped() {
        backend.on("POST /api/tasks", 201, TASK.formatted("READY"));

        FakeBackend.Result result = backend.run("add-task", "--title", "Draft release notes", "--kind", "chat",
                "--prompt", "Read the git log and write release notes.");

        assertThat(backend.onlyRequest().body()).isEqualTo(
                "{\"title\":\"Draft release notes\",\"kind\":\"chat\",\"prompt\":\"Read the git log and write release notes.\"}");
        assertThat(result.out()).isEqualTo("Added task tests-billing (ready).\n");
    }

    @Test
    void addTaskNeedsATitleAKindAndExactlyOnePrompt() {
        assertUsageError(backend.run("add-task", "--kind", "chat", "--prompt", "x"), "add-task needs --title");
        assertUsageError(backend.run("add-task", "--title", "T", "--prompt", "x"), "add-task needs --kind");
        assertUsageError(backend.run("add-task", "--title", "T", "--kind", "chat"),
                "add-task needs either --prompt or --prompt-file");
        assertUsageError(backend.run("add-task", "--title", "T", "--kind", "chat", "--prompt", "x", "--prompt-file", "f"),
                "add-task needs either --prompt or --prompt-file");
        assertUsageError(backend.run("add-task", "--title", "T", "--kind", "chat", "--prompt", "x", "--rank", "high"),
                "--rank must be a whole number");
        assertThat(backend.requests()).isEmpty();
    }

    @Test
    void addTaskWithAMissingPromptFileFailsWithoutCallingTheBackend() {
        FakeBackend.Result result = backend.run("add-task", "--title", "T", "--kind", "chat", "--prompt-file", "no/such/file.txt");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.err()).startsWith("Cannot read the prompt file no/such/file.txt");
        assertThat(backend.requests()).isEmpty();
    }

    @Test
    void theOwnerButtonsPostToTheTaskWithoutABody() {
        backend.on("POST /api/tasks/tests-billing/approve", TASK.formatted("READY"));
        backend.on("POST /api/tasks/tests-billing/cancel", TASK.formatted("CANCELLED"));
        backend.on("POST /api/tasks/tests-billing/pause", TASK.formatted("PAUSED"));
        backend.on("POST /api/tasks/tests-billing/resume", TASK.formatted("READY"));

        assertThat(backend.run("approve", "tests-billing").out()).isEqualTo("Task tests-billing is now ready.\n");
        assertThat(backend.run("cancel", "tests-billing").out()).isEqualTo("Task tests-billing is now cancelled.\n");
        assertThat(backend.run("pause-task", "tests-billing").out()).isEqualTo("Task tests-billing is now paused.\n");
        assertThat(backend.run("resume-task", "tests-billing").out()).isEqualTo("Task tests-billing is now ready.\n");

        assertThat(backend.requests()).extracting(FakeBackend.Request::target).containsExactly(
                "/api/tasks/tests-billing/approve", "/api/tasks/tests-billing/cancel",
                "/api/tasks/tests-billing/pause", "/api/tasks/tests-billing/resume");
        assertThat(backend.requests()).allSatisfy(request -> {
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.body()).isEmpty();
        });
    }

    @Test
    void editTaskPatchesOnlyWhatWasTypedAndClearsOnRequest() {
        backend.on("PATCH /api/tasks/tests-billing", TASK.formatted("READY"));

        FakeBackend.Result result = backend.run("edit-task", "tests-billing", "--title", "New title", "--base-branch", "develop",
                "--max-minutes", "50", "--disable", "--no-review", "--clear", "deadline, cost,route");

        assertThat(result.err()).isEmpty();
        assertThat(result.exitCode()).isZero();
        FakeBackend.Request request = backend.onlyRequest();
        assertThat(request.method()).isEqualTo("PATCH");
        assertThat(request.target()).isEqualTo("/api/tasks/tests-billing");
        assertThat(ApiClient.parse(request.body())).isEqualTo(ApiClient.parse("""
                {"title": "New title", "workspace": {"baseBranch": "develop"},
                 "estimate": {"maxMinutes": 50, "costPercent": null}, "enabled": false, "needsReview": false,
                 "deadline": null, "routeId": null}
                """));
        assertThat(result.out()).isEqualTo("Changed task tests-billing.\n");
    }

    @Test
    void editTaskNeedsSomethingToChange() {
        FakeBackend.Result nothing = backend.run("edit-task", "tests-billing");
        assertThat(nothing.exitCode()).isEqualTo(2);
        assertThat(nothing.err()).contains("edit-task needs at least one option");

        FakeBackend.Result both = backend.run("edit-task", "tests-billing", "--enable", "--disable");
        assertThat(both.exitCode()).isEqualTo(2);
        assertThat(both.err()).contains("--enable or --disable, not both");

        FakeBackend.Result unknown = backend.run("edit-task", "tests-billing", "--clear", "title");
        assertThat(unknown.exitCode()).isEqualTo(2);
        assertThat(unknown.err()).contains("--clear takes rank, base-branch");
        assertThat(backend.requests()).isEmpty();
    }

    @Test
    void rankPatchesTheTask() {
        backend.on("PATCH /api/tasks/tests-billing", TASK.formatted("READY").replace("\"rank\": 20", "\"rank\": 5"));

        FakeBackend.Result result = backend.run("rank", "tests-billing", "5");

        assertThat(result.exitCode()).isZero();
        FakeBackend.Request request = backend.onlyRequest();
        assertThat(request.method()).isEqualTo("PATCH");
        assertThat(request.target()).isEqualTo("/api/tasks/tests-billing");
        assertThat(request.body()).isEqualTo("{\"rank\":5}");
        assertThat(result.out()).isEqualTo("Task tests-billing now has rank 5.\n");
    }

    @Test
    void anIdWithOddCharactersIsEscapedInThePath() {
        backend.run("task", "my task/1");

        assertThat(backend.onlyRequest().target()).isEqualTo("/api/tasks/my%20task%2F1");
    }

    private static void assertUsageError(FakeBackend.Result result, String message) {
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains(message).contains("Usage: gleaner add-task");
        assertThat(result.out()).isEmpty();
    }
}
