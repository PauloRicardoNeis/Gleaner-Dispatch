package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
    void aRepeatOfTheSameNumbersKeepsTheTimeTheyFirstCame() {
        String numbers = """
                {"session_id": "a", "rate_limits": {"five_hour": {"used_percentage": 20, "resets_at": 1796014800}}}""";
        statusLine.acceptText(numbers);

        // An idle session redraws (vim mode, permission mode): same numbers, so not a new reading.
        clock.now = NOW.plus(Duration.ofMinutes(20));
        assertThat(statusLine.acceptText(numbers)).extracting(WindowReading::takenAt).containsExactly(NOW);
        clock.now = NOW.plus(Duration.ofMinutes(31));
        assertThat(source.read()).isEmpty();

        // New numbers mean a new answer came in: dated now.
        assertThat(statusLine.acceptText(numbers.replace("20", "22")))
                .extracting(WindowReading::takenAt).containsExactly(clock.now);
        assertThat(source.read()).extracting(WindowReading::usedPercent).containsExactly(22.0);
    }

    @Test
    void anIdleSessionsOldNumbersDoNotReplaceAnotherSessionsNewerOnes() {
        String idle = """
                {"session_id": "idle", "rate_limits": {"five_hour": {"used_percentage": 20, "resets_at": 1796014800}}}""";
        statusLine.acceptText(idle);
        clock.now = NOW.plus(Duration.ofMinutes(5));
        statusLine.acceptText("""
                {"session_id": "busy", "rate_limits": {"five_hour": {"used_percentage": 35, "resets_at": 1796014800}}}""");
        clock.now = NOW.plus(Duration.ofMinutes(10));
        statusLine.acceptText(idle);

        assertThat(statusLine.latest().takenAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        assertThat(source.read()).extracting(WindowReading::usedPercent).containsExactly(35.0);
    }

    @Test
    void aPostDatedLaterIsNotReplacedByOneDatedEarlierThatFinishesAfterIt() throws Exception {
        // Post A reads the clock first and is then held up; post B comes in meanwhile. Whatever
        // the order they finish in, the kept reading must be the later one, B.
        CountDownLatch aReadTheClock = new CountDownLatch(1);
        CountDownLatch bDone = new CountDownLatch(1);
        Clock slowForA = new Clock() {
            private final AtomicInteger calls = new AtomicInteger();

            @Override
            public Instant instant() {
                Instant now = NOW.plusSeconds(calls.incrementAndGet());
                if (Thread.currentThread().getName().equals("post-a")) {
                    aReadTheClock.countDown();
                    try {
                        // B cannot get past A while A holds the lock; give up waiting after a moment.
                        bDone.await(500, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return now;
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }
        };
        ClaudeStatusLine shared = new ClaudeStatusLine(slowForA);
        Thread a = new Thread(() -> shared.acceptText("""
                {"session_id": "a", "rate_limits": {"five_hour": {"used_percentage": 10, "resets_at": 1796014800}}}"""),
                "post-a");
        Thread b = new Thread(() -> {
            shared.acceptText("""
                    {"session_id": "b", "rate_limits": {"five_hour": {"used_percentage": 15, "resets_at": 1796014800}}}""");
            bDone.countDown();
        }, "post-b");

        a.start();
        assertThat(aReadTheClock.await(5, TimeUnit.SECONDS)).isTrue();
        b.start();
        a.join(5000);
        b.join(5000);

        assertThat(shared.latest().readings()).extracting(WindowReading::usedPercent).containsExactly(15.0);
        assertThat(shared.latest().takenAt()).isEqualTo(NOW.plusSeconds(2));
    }

    @Test
    void aWindowWithAResetTimeThatIsNotATimeIsLeftOutAndTheOthersKept() {
        assertThat(statusLine.acceptText("""
                {"rate_limits": {"five_hour": {"used_percentage": 23, "resets_at": 1796014800},
                                 "seven_day": {"used_percentage": 50, "resets_at": -9223372036854775808},
                                 "other_a": {"used_percentage": 50, "resets_at": 1e400},
                                 "other_b": {"used_percentage": 50, "resets_at": 123456789012345678901234567890},
                                 "other_c": {"used_percentage": 50, "resets_at": "soon"}}}"""))
                .containsExactly(new WindowReading("five_hour", null, 23, Instant.ofEpochSecond(1796014800), NOW));
    }

    @Test
    void refusesWhatIsNotAJsonObject() {
        assertThatThrownBy(() -> statusLine.acceptText("not json")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> statusLine.acceptText("[1, 2]")).isInstanceOf(IllegalArgumentException.class);
        assertThat(statusLine.latest()).isNull();
    }
}
