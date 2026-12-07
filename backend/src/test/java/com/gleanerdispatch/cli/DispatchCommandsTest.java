package com.gleanerdispatch.cli;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * The dispatcher and run commands against a fake backend. Their answers have no fixed shape
 * yet, so these tests use made-up fields and check that whatever comes back is shown.
 */
class DispatchCommandsTest {

    private final FakeBackend backend = new FakeBackend();

    @AfterEach
    void stop() {
        backend.close();
    }

    @Test
    void pauseWithoutArgumentsSendsAnEmptyObject() {
        backend.on("POST /api/dispatch/pause", "{\"paused\": true, \"mode\": \"AUTO\"}");

        FakeBackend.Result result = backend.run("pause");

        assertThat(result.exitCode()).isZero();
        FakeBackend.Request request = backend.onlyRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.target()).isEqualTo("/api/dispatch/pause");
        assertThat(request.contentType()).isEqualTo("application/json");
        assertThat(request.body()).isEqualTo("{}");
        assertThat(result.out()).isEqualTo("""
                Dispatch is paused. Nothing new starts until: gleaner resume
                  Paused: yes
                  Mode:   auto
                """);
    }

    @Test
    void pauseOnePlanWithAReason() {
        backend.on("POST /api/dispatch/pause", 204, "");

        FakeBackend.Result result = backend.run("pause", "claude-max", "--reason", "big week");

        assertThat(result.exitCode()).isZero();
        assertThat(backend.onlyRequest().body()).isEqualTo("{\"planId\":\"claude-max\",\"reason\":\"big week\"}");
        assertThat(result.out()).isEqualTo("Dispatch is paused for plan claude-max. Undo with: gleaner resume claude-max\n");
    }

    @Test
    void resumeEverythingOrOnePlan() {
        backend.on("POST /api/dispatch/resume", 204, "");

        assertThat(backend.run("resume").out()).isEqualTo("Dispatch is running again.\n");
        assertThat(backend.run("resume", "claude-max").out()).isEqualTo("Dispatch is running again for plan claude-max.\n");

        assertThat(backend.requests()).extracting(FakeBackend.Request::method, FakeBackend.Request::target, FakeBackend.Request::body)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("POST", "/api/dispatch/resume", "{}"),
                        org.assertj.core.groups.Tuple.tuple("POST", "/api/dispatch/resume", "{\"planId\":\"claude-max\"}"));
    }

    @Test
    void dispatchShowsTheStateAndTheLatestDecisions() {
        backend.on("GET /api/dispatch", "{\"mode\": \"AUTO\", \"paused\": false, \"pausedPlans\": [], \"runningRuns\": 1}");
        backend.on("GET /api/dispatch/decisions", """
                [{"id": 12, "at": "2026-11-30T11:57:00Z", "taskId": "tests-billing", "executorId": "claude-code-local",
                  "decision": "STARTED", "reason": "8% spendable, task costs 6%", "internal": {"x": 1}},
                 {"id": 11, "at": "2026-11-30T11:42:00Z", "taskId": "coverage", "executorId": null,
                  "decision": "SKIPPED", "reason": "no executor with room"}]
                """);

        FakeBackend.Result result = backend.run("dispatch", "--limit", "5");

        assertThat(result.exitCode()).isZero();
        assertThat(backend.requests()).extracting(FakeBackend.Request::target)
                .containsExactly("/api/dispatch", "/api/dispatch/decisions?limit=5");
        assertThat(result.out()).isEqualTo("""
                Dispatch
                  Mode:         auto
                  Paused:       no
                  Paused plans: none
                  Running runs: 1

                Latest decisions
                  AT                TASK ID        EXECUTOR ID        DECISION  REASON
                  2026-11-30 12:57  tests-billing  claude-code-local  started   8% spendable, task costs 6%
                  2026-11-30 12:42  coverage       -                  skipped   no executor with room
                """);
    }

    @Test
    void aTableLeavesOutWhatDoesNotFitACellAndKeepsReasonsWhole() {
        backend.on("GET /api/dispatch", """
                {"mode": "DRY_RUN", "plans": [
                  {"planId": "chatgpt-plus", "budgetPercent": 0,
                   "budgetReason": "window chatgpt-plus.five_hour: cold start: too little history to forecast",
                   "windows": [{"windowId": "chatgpt-plus.five_hour", "kind": "five_hour", "lengthMinutes": 300}]},
                  {"planId": "google", "budgetPercent": 0, "budgetReason": "window google.daily: no forecast yet",
                   "windows": [{"windowId": "google.daily", "kind": "daily", "lengthMinutes": 1440}]}]}
                """);
        backend.on("GET /api/dispatch/decisions", "[]");

        FakeBackend.Result result = backend.run("dispatch");

        assertThat(result.out()).isEqualTo("""
                Dispatch
                  Mode: dry_run
                  Plans:
                    PLAN ID       BUDGET PERCENT  BUDGET REASON
                    chatgpt-plus  0               window chatgpt-plus.five_hour: cold start: too little history to forecast
                    google        0               window google.daily: no forecast yet

                Latest decisions: none yet.
                """);
    }

    @Test
    void dispatchAsJsonPrintsBothAnswersInOneObject() {
        backend.on("GET /api/dispatch", "{\"mode\": \"AUTO\"}");
        backend.on("GET /api/dispatch/decisions", "[]");

        FakeBackend.Result result = backend.run("dispatch", "--json");

        assertThat(backend.requests().get(1).target()).isEqualTo("/api/dispatch/decisions?limit=10");
        JsonNode printed = ApiClient.parse(result.out());
        assertThat(printed).isEqualTo(ApiClient.parse("{\"dispatch\": {\"mode\": \"AUTO\"}, \"decisions\": []}"));
    }

    @Test
    void dispatchWithoutDecisionsSaysSo() {
        backend.on("GET /api/dispatch", "{\"mode\": \"AUTO\"}");
        backend.on("GET /api/dispatch/decisions", "[]");

        assertThat(backend.run("dispatch").out()).endsWith("\nLatest decisions: none yet.\n");
    }

    @Test
    void runsListsTheLatestRuns() {
        backend.on("GET /api/runs", """
                [{"id": 7, "taskId": "tests-billing", "executorId": "claude-code-local", "status": "RUNNING",
                  "startedAt": "2026-11-30T11:57:00Z", "finishedAt": null, "transcriptFile": "data/runs/7.log"},
                 {"id": 6, "taskId": "coverage", "executorId": "claude-code-local", "status": "SUCCEEDED",
                  "startedAt": "2026-11-30T09:00:00Z", "finishedAt": "2026-11-30T09:20:00Z", "transcriptFile": "data/runs/6.log"}]
                """);

        FakeBackend.Result result = backend.run("runs", "--limit", "2");

        assertThat(result.exitCode()).isZero();
        assertThat(backend.onlyRequest().method()).isEqualTo("GET");
        assertThat(backend.onlyRequest().target()).isEqualTo("/api/runs?limit=2");
        assertThat(result.out()).isEqualTo("""
                ID  TASK ID        STATUS     EXECUTOR ID        STARTED AT        FINISHED AT
                7   tests-billing  running    claude-code-local  2026-11-30 12:57  -
                6   coverage       succeeded  claude-code-local  2026-11-30 10:00  2026-11-30 10:20

                Everything about one run: gleaner run <id>
                """);
    }

    @Test
    void runsUnderstandsAListWrappedInAnObjectAndAnEmptyList() {
        backend.on("GET /api/runs", "{\"total\": 1, \"runs\": [{\"runId\": \"r-1\", \"outcome\": \"FAILED\"}]}");
        assertThat(backend.run("runs").out()).startsWith("""
                RUN ID  OUTCOME
                r-1     failed
                """);
        assertThat(backend.requests().get(0).target()).isEqualTo("/api/runs?limit=20");

        backend.on("GET /api/runs", "[]");
        assertThat(backend.run("runs").out()).isEqualTo("No runs yet.\n");
    }

    @Test
    void runShowsWhateverFieldsTheRunHas() {
        backend.on("GET /api/runs/7", """
                {"id": 7, "taskId": "tests-billing", "status": "FAILED", "startedAt": "2026-11-30T11:00:00Z",
                 "duration": "PT12M", "exitCode": 1, "error": "tests did not compile", "delivery": {"branch": "gleaner/tests-billing"}}
                """);

        FakeBackend.Result result = backend.run("run", "7");

        assertThat(backend.onlyRequest().target()).isEqualTo("/api/runs/7");
        assertThat(result.out()).isEqualTo("""
                Id:         7
                Task id:    tests-billing
                Status:     failed
                Started at: 2026-11-30 12:00 (1 h ago)
                Duration:   12 min
                Exit code:  1
                Error:      tests did not compile
                Delivery:
                  Branch: gleaner/tests-billing
                """);
    }

    @Test
    void runNowPostsToTheTaskWithAnOptionalExecutor() {
        backend.on("POST /api/tasks/tests-billing/run-now", 202, "{\"runId\": 8, \"status\": \"RUNNING\"}");

        FakeBackend.Result first = backend.run("run-now", "tests-billing");
        FakeBackend.Result second = backend.run("run-now", "tests-billing", "--executor", "codex-local");

        assertThat(first.exitCode()).isZero();
        assertThat(first.out()).isEqualTo("""
                Asked for a run of task tests-billing now.
                  Run id: 8
                  Status: running
                """);
        assertThat(second.exitCode()).isZero();
        assertThat(backend.requests()).extracting(FakeBackend.Request::method, FakeBackend.Request::target, FakeBackend.Request::body)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("POST", "/api/tasks/tests-billing/run-now", "{}"),
                        org.assertj.core.groups.Tuple.tuple("POST", "/api/tasks/tests-billing/run-now", "{\"executorId\":\"codex-local\"}"));
    }

    @Test
    void cancelRunPostsToTheRun() {
        backend.on("POST /api/runs/7/cancel", "{\"id\": 7, \"status\": \"CANCELLED\"}");

        FakeBackend.Result result = backend.run("cancel-run", "7");

        assertThat(backend.onlyRequest().method()).isEqualTo("POST");
        assertThat(backend.onlyRequest().target()).isEqualTo("/api/runs/7/cancel");
        assertThat(backend.onlyRequest().body()).isEmpty();
        assertThat(result.out()).isEqualTo("""
                Asked to cancel run 7.
                  Id:     7
                  Status: cancelled
                """);
    }

    @Test
    void anOlderBackendWithoutTheseEndpointsGetsAClearMessage() {
        for (String[] command : new String[][] { { "pause" }, { "resume" }, { "dispatch" }, { "runs" }, { "run", "7" },
                { "run-now", "tests-billing" }, { "cancel-run", "7" } }) {
            FakeBackend.Result result = backend.run(command);

            assertThat(result.exitCode()).as(command[0]).isEqualTo(1);
            assertThat(result.err()).as(command[0]).startsWith("This backend version does not have that feature yet (");
            assertThat(result.out()).as(command[0]).isEmpty();
        }
    }

    @Test
    void aMissingRunOnABackendThatHasRunsShowsTheBackendsOwnMessage() {
        backend.on("GET /api/runs/99", 404, "{\"title\": \"Not Found\", \"status\": 404, \"detail\": \"Unknown run 99.\"}");

        FakeBackend.Result result = backend.run("run", "99");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.err()).isEqualTo("Unknown run 99.\n");
    }
}
