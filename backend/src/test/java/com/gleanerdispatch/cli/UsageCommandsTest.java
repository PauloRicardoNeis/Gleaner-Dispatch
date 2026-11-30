package com.gleanerdispatch.cli;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** status, sample, events and collectors against a fake backend. "Now" is 12:00 UTC, shown as 13:00 local. */
class UsageCommandsTest {

    private static final String STATUS = """
            {"lastTickAt": "2026-11-30T11:57:00Z",
             "plans": [
               {"plan": {"id": "claude-max", "provider": "anthropic", "name": "Claude Max"},
                "windows": [
                  {"windowId": "claude-max.five_hour", "kind": "five_hour",
                   "latest": {"id": 9, "windowId": "claude-max.five_hour", "takenAt": "2026-11-30T11:55:00Z",
                              "usedPercent": 37.0, "resetsAt": "2026-11-30T15:12:00Z", "source": "OAUTH_USAGE", "note": null},
                   "forecast": {"id": 4, "windowId": "claude-max.five_hour", "computedAt": "2026-11-30T11:57:00Z",
                                "resetsAt": "2026-11-30T15:12:00Z", "usedPercent": 37.0, "leftoverP10": 12.0,
                                "leftoverP50": 30.4, "leftoverP90": 45.0, "spendablePercent": 8.0,
                                "inProtectedHours": false, "status": "OK"}},
                  {"windowId": "claude-max.seven_day", "kind": "seven_day",
                   "latest": {"id": 8, "windowId": "claude-max.seven_day", "takenAt": "2026-11-30T09:00:00Z",
                              "usedPercent": 61.5, "resetsAt": null, "source": "MANUAL", "note": null},
                   "forecast": {"id": 5, "windowId": "claude-max.seven_day", "computedAt": "2026-11-30T11:57:00Z",
                                "resetsAt": "2026-12-02T18:00:00Z", "usedPercent": 61.5, "leftoverP10": null,
                                "leftoverP50": null, "leftoverP90": null, "spendablePercent": 0.0,
                                "inProtectedHours": true, "status": "COLD_START"}}]},
               {"plan": {"id": "chatgpt-plus", "provider": "openai", "name": "ChatGPT Plus"},
                "windows": [
                  {"windowId": "chatgpt-plus.five_hour", "kind": "five_hour", "latest": null, "forecast": null}]}]}
            """;

    private final FakeBackend backend = new FakeBackend();

    @AfterEach
    void stop() {
        backend.close();
    }

    @Test
    void statusShowsEveryWindowWithItsReadingAndForecast() {
        backend.on("GET /api/status", STATUS);

        FakeBackend.Result result = backend.run("status");

        assertThat(result.exitCode()).isZero();
        assertThat(result.err()).isEmpty();
        assertThat(result.out()).isEqualTo("""
                Gleaner Dispatch at URL
                Last tick: 2026-11-30 12:57 (3 min ago)

                PLAN          WINDOW                  USED   RESETS IN   READING                 LEFTOVER P10/P50/P90  SPENDABLE  FORECAST
                Claude Max    claude-max.five_hour    37%    3 h 12 min  5 min ago, oauth_usage  12% / 30.4% / 45%     8%         ok
                Claude Max    claude-max.seven_day    61.5%  2 d 6 h     3 h ago, manual         -                     0%         cold start, protected hours
                ChatGPT Plus  chatgpt-plus.five_hour  -      -           no reading              -                     -          none yet
                """.replace("URL", backend.url()));
        // The backend has no dispatcher yet: status asks, gets a 404 and says nothing about it.
        assertThat(backend.requests()).extracting(FakeBackend.Request::method, FakeBackend.Request::target)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("GET", "/api/status"),
                        org.assertj.core.groups.Tuple.tuple("GET", "/api/dispatch"));
    }

    @Test
    void statusAddsTheDispatchModeAndPauseStateWhenTheBackendHasThem() {
        backend.on("GET /api/status", "{\"lastTickAt\": null, \"plans\": []}");
        backend.on("GET /api/dispatch", """
                {"mode": "AUTO", "paused": true, "pausedPlans": ["claude-max"], "reason": "holiday", "running": false, "since": null}
                """);

        FakeBackend.Result result = backend.run("status");

        assertThat(result.exitCode()).isZero();
        assertThat(result.out()).contains("Last tick: none yet\n")
                .contains("Dispatch:  mode auto, paused, paused plans claude-max, reason holiday, not running\n")
                .contains("No plans.");
    }

    @Test
    void statusAsJsonPrintsTheBackendAnswerUntouched() {
        backend.on("GET /api/status", STATUS);

        FakeBackend.Result result = backend.run("status", "--json");

        assertThat(result.exitCode()).isZero();
        assertThat(result.out()).isEqualTo(STATUS.strip() + "\n");
        assertThat(backend.onlyRequest().target()).isEqualTo("/api/status");
    }

    @Test
    void sampleRecordsAManualReading() {
        backend.on("POST /api/usage/samples", 201, """
                {"id": 3, "windowId": "claude-max.five_hour", "takenAt": "2026-11-30T12:00:00Z", "usedPercent": 37.5,
                 "resetsAt": "2026-11-30T15:12:00Z", "source": "MANUAL", "note": null}
                """);

        FakeBackend.Result result = backend.run("sample", "claude-max.five_hour", "37.5", "--resets-at", "2026-11-30T16:12");

        assertThat(result.exitCode()).isZero();
        FakeBackend.Request request = backend.onlyRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.target()).isEqualTo("/api/usage/samples");
        assertThat(request.contentType()).isEqualTo("application/json");
        // 16:12 without a zone is local time, one hour ahead of UTC.
        assertThat(request.body())
                .isEqualTo("{\"windowId\":\"claude-max.five_hour\",\"usedPercent\":37.5,\"resetsAt\":\"2026-11-30T15:12:00Z\"}");
        assertThat(result.out())
                .isEqualTo("Recorded claude-max.five_hour at 37.5% used, resets 2026-11-30 16:12 (in 3 h 12 min).\n");
    }

    @Test
    void sampleWithoutAResetTimeSendsNone() {
        backend.on("POST /api/usage/samples", 201, """
                {"id": 3, "windowId": "w.daily", "takenAt": "2026-11-30T12:00:00Z", "usedPercent": 5.0, "source": "MANUAL"}
                """);

        FakeBackend.Result result = backend.run("sample", "w.daily", "5");

        assertThat(backend.onlyRequest().body()).isEqualTo("{\"windowId\":\"w.daily\",\"usedPercent\":5.0}");
        assertThat(result.out()).isEqualTo("Recorded w.daily at 5% used.\n");
    }

    @Test
    void sampleRejectsAPercentageOutOfRangeBeforeCallingTheBackend() {
        FakeBackend.Result result = backend.run("sample", "w.daily", "137");

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("usedPercent must be between 0 and 100").contains("Usage: gleaner sample <windowId>");
        assertThat(backend.requests()).isEmpty();
    }

    @Test
    void eventsShowsTheNewestOnesOldestFirst() {
        backend.on("GET /api/events", """
                [{"id": 3, "at": "2026-11-30T11:45:00Z", "type": "tick", "message": "2 collector(s), 1 sample(s) stored"},
                 {"id": 1, "at": "2026-11-30T11:15:00Z", "type": "tick", "message": "first"},
                 {"id": 2, "at": "2026-11-30T11:30:00Z", "type": "source_failure", "message": "claude oauth-usage:\\n HTTP 401"}]
                """);

        FakeBackend.Result result = backend.run("events", "--limit", "2");

        assertThat(result.exitCode()).isZero();
        assertThat(backend.onlyRequest().target()).isEqualTo("/api/events?limit=2");
        assertThat(result.out()).isEqualTo("""
                TIME              TYPE            MESSAGE
                2026-11-30 12:30  source_failure  claude oauth-usage: HTTP 401
                2026-11-30 12:45  tick            2 collector(s), 1 sample(s) stored
                """);
    }

    @Test
    void collectorsShowsTheStateOfEverySource() {
        backend.on("GET /api/collectors", """
                [{"collector": "claude", "source": "oauth-usage", "state": "OK", "lastGoodAt": "2026-11-30T11:45:00Z",
                  "brokenSince": null, "failedAttempts": 0, "lastError": null},
                 {"collector": "codex", "source": "app-server", "state": "BROKEN", "lastGoodAt": null,
                  "brokenSince": "2026-11-30T08:00:00Z", "failedAttempts": 16, "lastError": "timed out after 20 s"}]
                """);

        FakeBackend.Result result = backend.run("collectors");

        assertThat(result.exitCode()).isZero();
        assertThat(backend.onlyRequest().target()).isEqualTo("/api/collectors");
        assertThat(result.out()).isEqualTo("""
                COLLECTOR  SOURCE       STATE   LAST GOOD   BROKEN SINCE      FAILED  LAST ERROR
                claude     oauth-usage  ok      15 min ago  -                 -       -
                codex      app-server   broken  -           2026-11-30 09:00  16      timed out after 20 s
                """);
    }

    @Test
    void collectorsBeforeTheFirstTickSaysSo() {
        backend.on("GET /api/collectors", "[]");

        assertThat(backend.run("collectors").out()).startsWith("No collector has reported yet.");
    }
}
