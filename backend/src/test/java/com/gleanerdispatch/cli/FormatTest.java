package com.gleanerdispatch.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/** Durations, times, tables, and the printer for JSON whose fields are not known in advance. */
class FormatTest {

    private final Format format = new Format(Clock.fixed(FakeBackend.NOW, ZoneOffset.UTC), FakeBackend.ZONE);
    private final JsonText text = new JsonText(format);

    @Test
    void durationsUseTheTwoBiggestUnits() {
        assertThat(Format.duration(Duration.parse("PT3H12M40S"))).isEqualTo("3 h 12 min");
        assertThat(Format.duration(Duration.ofHours(3))).isEqualTo("3 h");
        assertThat(Format.duration(Duration.ofMinutes(12))).isEqualTo("12 min");
        assertThat(Format.duration(Duration.ofSeconds(45))).isEqualTo("45 s");
        assertThat(Format.duration(Duration.ZERO)).isEqualTo("0 s");
        assertThat(Format.duration(Duration.ofHours(52))).isEqualTo("2 d 4 h");
        assertThat(Format.duration(Duration.ofDays(7))).isEqualTo("7 d");
        assertThat(Format.duration(Duration.ofMinutes(-90))).isEqualTo("1 h 30 min");
    }

    @Test
    void percentagesDropNeedlessDecimals() {
        assertThat(Format.percent(37.0)).isEqualTo("37%");
        assertThat(Format.percent(37.46)).isEqualTo("37.5%");
        assertThat(Format.percent(0.0)).isEqualTo("0%");
        assertThat(Format.percent(null)).isEqualTo("-");
    }

    @Test
    void timesAreShownInTheLocalZone() {
        Instant at = Instant.parse("2026-11-30T09:05:00Z");

        assertThat(format.time(at)).isEqualTo("2026-11-30 10:05");
        assertThat(format.ago(at)).isEqualTo("2 h 55 min ago");
        assertThat(format.timeWithDistance(at)).isEqualTo("2026-11-30 10:05 (2 h 55 min ago)");
        assertThat(format.relative(FakeBackend.NOW.plusSeconds(20))).isEqualTo("just now");
        assertThat(format.until(Instant.parse("2026-11-30T15:12:00Z"))).isEqualTo("3 h 12 min");
        assertThat(format.until(at)).isEqualTo("passed");
        assertThat(format.until(null)).isEqualTo("-");
    }

    @Test
    void typedTimesMayBeUtcOffsetOrLocal() {
        assertThat(format.parseTime("2026-11-30T09:00:00Z", "--resets-at")).isEqualTo(Instant.parse("2026-11-30T09:00:00Z"));
        assertThat(format.parseTime("2026-11-30T09:00:00+02:00", "--resets-at")).isEqualTo(Instant.parse("2026-11-30T07:00:00Z"));
        assertThat(format.parseTime("2026-11-30T09:00", "--resets-at")).isEqualTo(Instant.parse("2026-11-30T08:00:00Z"));
        assertThat(format.parseDeadline("2026-12-15", "--deadline")).isEqualTo(Instant.parse("2026-12-15T00:00:00Z"));
        assertThatThrownBy(() -> format.parseTime("tomorrow", "--resets-at"))
                .isInstanceOf(CliException.class)
                .hasMessageContaining("--resets-at must be a time such as 2026-11-30T09:00:00Z");
    }

    @Test
    void labelsAndWordsAreMadeReadable() {
        assertThat(Format.label("baseBranch")).isEqualTo("Base branch");
        assertThat(Format.label("leftoverP10")).isEqualTo("Leftover p10");
        assertThat(Format.word("NEEDS_REVIEW")).isEqualTo("needs_review");
    }

    @Test
    void tablesPadColumnsAndShowADashForMissingCells() {
        String table = new TextTable("ID", "STATUS", "TITLE")
                .row("a", "ready", "First")
                .row("longer-id", null, "")
                .render();

        assertThat(table).isEqualTo("""
                ID         STATUS  TITLE
                a          ready   First
                longer-id  -       -
                """);
    }

    @Test
    void anUnknownJsonObjectBecomesLabelledLines() {
        JsonNode run = ApiClient.parse("""
                {"id": 7, "taskId": "tests-billing", "status": "SUCCEEDED", "startedAt": "2026-11-30T11:00:00Z",
                 "timeLimit": "PT45M", "dryRun": false, "error": null, "costPercent": 4.0, "tags": ["a", "b"],
                 "empty": [], "delivery": {"kind": "BRANCH", "branch": "gleaner/tests-billing"},
                 "summary": "Added 12 tests.\\nAll pass.",
                 "steps": [{"name": "clone", "seconds": 4}, {"name": "agent", "seconds": 600, "note": "ok"}]}
                """);

        assertThat(text.describe(run, "")).isEqualTo("""
                Id:           7
                Task id:      tests-billing
                Status:       succeeded
                Started at:   2026-11-30 12:00 (1 h ago)
                Time limit:   45 min
                Dry run:      no
                Cost percent: 4
                Tags:         a, b
                Empty:        none
                Delivery:
                  Kind:   branch
                  Branch: gleaner/tests-billing
                Summary:
                  Added 12 tests.
                  All pass.
                Steps:
                  NAME   SECONDS  NOTE
                  clone  4        -
                  agent  600      ok
                """);
    }

    @Test
    void aListBecomesATableOfThePreferredColumnsWhenTheyArePresent() {
        JsonNode runs = ApiClient.parse("""
                [{"id": 1, "transcript": "/tmp/1.log", "status": "RUNNING", "taskId": "a"},
                 {"id": 2, "transcript": "/tmp/2.log", "status": "FAILED", "taskId": "b"}]
                """);

        assertThat(text.table(runs, "", List.of("id", "taskId", "status"))).isEqualTo("""
                ID  TASK ID  STATUS
                1   a        running
                2   b        failed
                """);
        assertThat(text.table(runs, "", List.of("nothing", "known"))).isEqualTo("""
                ID  TRANSCRIPT  STATUS   TASK ID
                1   /tmp/1.log  running  a
                2   /tmp/2.log  failed   b
                """);
    }

    @Test
    void theListIsFoundBareOrWrappedInAnObject() {
        assertThat(JsonText.listIn(ApiClient.parse("[1, 2]"))).hasSize(2);
        assertThat(JsonText.listIn(ApiClient.parse("{\"total\": 3, \"runs\": [1, 2, 3]}"))).hasSize(3);
        assertThat(JsonText.listIn(ApiClient.parse("{\"total\": 3}"))).isNull();
    }
}
