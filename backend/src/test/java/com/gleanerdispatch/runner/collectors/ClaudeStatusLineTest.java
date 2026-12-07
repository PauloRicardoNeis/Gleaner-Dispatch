package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.usage.SampleSource;

/**
 * The status line source, from a recorded status line object (the shape documented in "Customize
 * your status line" on code.claude.com, rate limits as a Max subscriber sees them). No Claude
 * Code and no sign-in are involved.
 */
class ClaudeStatusLineTest {

    /** An hour before the first reset in the fixture (1796014800 = 2026-11-30T05:00:00Z). */
    private static final Instant NOW = Instant.parse("2026-11-30T04:00:00Z");

    /** A clock the test moves forward. */
    static final class MovingClock extends Clock {
        Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MovingClock clock = new MovingClock();
    private final ClaudeStatusLine statusLine = new ClaudeStatusLine(clock);
    private final ClaudeStatusLineSource source = new ClaudeStatusLineSource(statusLine, Duration.ofMinutes(30), clock);

    @Test
    void keepsTheRateLimitsOfARecordedStatusLine() throws Exception {
        List<WindowReading> kept = statusLine.acceptText(ClaudeCollectorTest.fixture("claude-statusline.json"));

        assertThat(kept).containsExactly(
                new WindowReading("five_hour", null, 23.5, Instant.ofEpochSecond(1796014800), NOW),
                new WindowReading("seven_day", null, 41.2, Instant.ofEpochSecond(1796385600), NOW));
        assertThat(ClaudeStatusLine.line(kept)).isEqualTo("Gleaner · 5h 24% · 7d 41%");
    }

    @Test
    void quietUntilAStatusLineHasPostedThenItsReadingsUntilTheyAreTooOld() throws Exception {
        assertThat(source.name()).isEqualTo("statusline");
        assertThat(source.sampleSource()).isEqualTo(SampleSource.STATUSLINE);
        assertThat(source.available()).isFalse();

        statusLine.acceptText(ClaudeCollectorTest.fixture("claude-statusline.json"));
        clock.now = NOW.plus(Duration.ofMinutes(29));
        assertThat(source.available()).isTrue();
        assertThat(source.read()).extracting(WindowReading::takenAt).containsOnly(NOW);

        clock.now = NOW.plus(Duration.ofMinutes(31));
        assertThat(source.available()).isTrue();
        assertThat(source.read()).isEmpty();
    }

    @Test
    void aWindowThatHasResetIsLeftOut() {
        // Posted ten minutes before the five-hour reset, read just after it: young enough to use.
        clock.now = Instant.ofEpochSecond(1796014800).minus(Duration.ofMinutes(10));
        statusLine.acceptText("""
                {"rate_limits": {"five_hour": {"used_percentage": 90, "resets_at": 1796014800},
                                 "seven_day": {"used_percentage": 50, "resets_at": 1796385600}}}""");
        clock.now = Instant.ofEpochSecond(1796014800).plusSeconds(1);

        assertThat(source.read()).extracting(WindowReading::kind).containsExactly("seven_day");
        // Posted after the reset, the stale window is not even kept.
        assertThat(statusLine.acceptText("""
                {"rate_limits": {"five_hour": {"used_percentage": 90, "resets_at": 1796014800}}}"""))
                .isEmpty();
    }

    @Test
    void aStatusLineWithoutRateLimitsChangesNothing() {
        statusLine.acceptText("""
                {"rate_limits": {"five_hour": {"used_percentage": 12, "resets_at": 1796014800}}}""");

        // An API-key session, the first moments of a session, odd values: nothing to keep.
        assertThat(statusLine.acceptText("{\"model\": {\"display_name\": \"Opus\"}}")).isEmpty();
        assertThat(statusLine.acceptText("{\"rate_limits\": null}")).isEmpty();
        assertThat(statusLine.acceptText("""
                {"rate_limits": {"five_hour": {"used_percentage": "12"}, "seven_day": {"used_percentage": -1},
                                 "other": 5}}""")).isEmpty();

        assertThat(statusLine.latest().readings()).extracting(WindowReading::usedPercent).containsExactly(12.0);
        assertThat(ClaudeStatusLine.line(List.of())).isEqualTo("Gleaner");
    }

    @Test
    void aPercentageOverOneHundredIsKeptAsOneHundred() {
        assertThat(statusLine.acceptText("{\"rate_limits\": {\"seven_day\": {\"used_percentage\": 104.5}}}"))
                .containsExactly(new WindowReading("seven_day", null, 100, null, NOW));
    }

    @Test
    void refusesWhatIsNotAJsonObject() {
        assertThatThrownBy(() -> statusLine.acceptText("not json")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> statusLine.acceptText("[1, 2]")).isInstanceOf(IllegalArgumentException.class);
        assertThat(statusLine.latest()).isNull();
    }
}
