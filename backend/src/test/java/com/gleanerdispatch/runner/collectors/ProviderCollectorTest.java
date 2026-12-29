package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;

/**
 * The source chain: which source wins, and that a broken source is reported once when it
 * breaks and once when it recovers. Uses the test plan (provider {@code anthropic}, windows
 * {@code five_hour} of 300 minutes and {@code seven_day}) and hand-made sources.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class ProviderCollectorTest {

    /** A source whose behaviour the test changes between ticks. */
    static class FakeSource implements UsageSource {
        final String name;
        final SampleSource sampleSource;
        boolean available = true;
        Exception failure;
        List<WindowReading> readings = List.of();
        int reads;

        FakeSource(String name, SampleSource sampleSource) {
            this.name = name;
            this.sampleSource = sampleSource;
        }

        public String name() {
            return name;
        }

        public SampleSource sampleSource() {
            return sampleSource;
        }

        public boolean available() {
            return available;
        }

        public List<WindowReading> read() throws Exception {
            reads++;
            if (failure != null) {
                throw failure;
            }
            return readings;
        }
    }

    @Autowired
    PlanRepository plans;

    @Autowired
    UsageWindowRepository windows;

    @Autowired
    EventRepository events;

    @Autowired
    CollectorSwitches switches;

    FakeSource best = new FakeSource("best", SampleSource.CLI);
    FakeSource fallback = new FakeSource("fallback", SampleSource.LOGS);
    /** Unique per test, so events left by other tests in the shared test database are not counted. */
    String name = "fake-" + UUID.randomUUID();
    ProviderCollector collector;

    @BeforeEach
    void createCollector() {
        collector = new ProviderCollector(name, "anthropic", List.of(best, fallback), plans, windows, events,
                switches, Clock.systemUTC());
        best.readings = List.of(new WindowReading("five_hour", null, 30, null, null));
        fallback.readings = List.of(new WindowReading("five_hour", null, 29, null, null));
    }

    @Test
    void usesTheBestSourceAndDoesNotTouchTheFallback() {
        List<NewUsageSample> samples = collector.collect();

        assertThat(samples).containsExactly(
                new NewUsageSample("test-plan.five_hour", null, 30, null, SampleSource.CLI, null));
        assertThat(fallback.reads).isZero();
        assertThat(eventMessages("source_failure")).isEmpty();
        assertThat(collector.status().get(0).state()).isEqualTo(ProviderCollector.State.WORKING);
        assertThat(collector.status().get(0).lastGoodAt()).isNotNull();
        assertThat(collector.status().get(1).state()).isEqualTo(ProviderCollector.State.UNKNOWN);
    }

    @Test
    void fallsBackWhenTheBestSourceFailsAndReportsItOnce() {
        best.failure = new SourceException("app-server did not answer");

        for (int tick = 0; tick < 3; tick++) {
            assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.LOGS);
        }

        assertThat(best.reads).isEqualTo(3); // still retried every tick, so recovery is noticed
        assertThat(eventMessages("source_failure"))
                .containsExactly(name + "/best: app-server did not answer (last good reading: never)");
        assertThat(eventMessages("source_recovered")).isEmpty();
        ProviderCollector.SourceStatus status = collector.status().get(0);
        assertThat(status.state()).isEqualTo(ProviderCollector.State.BROKEN);
        assertThat(status.failedAttempts()).isEqualTo(3);
        assertThat(status.lastError()).isEqualTo("app-server did not answer");
    }

    @Test
    void reportsRecoveryOnceAndASecondBreakAgain() {
        collector.collect();
        Instant firstGood = collector.status().get(0).lastGoodAt();

        best.failure = new java.io.IOException("connection refused");
        collector.collect();
        collector.collect();
        best.failure = null;
        assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.CLI);
        collector.collect();
        best.failure = new java.io.IOException("connection refused again");
        collector.collect();

        assertThat(eventMessages("source_failure")).hasSize(2);
        assertThat(eventMessages("source_failure").get(0))
                .isEqualTo(name + "/best: connection refused (last good reading: " + firstGood + ")");
        assertThat(eventMessages("source_recovered")).hasSize(1);
        assertThat(eventMessages("source_recovered").get(0))
                .startsWith(name + "/best: working again after 2 failed attempt(s), broken since ");
    }

    @Test
    void everySourceBrokenGivesNoSamplesAndOneEventEach() {
        best.failure = new SourceException("first is down");
        fallback.failure = new NullPointerException(); // no message: the class name is reported instead

        assertThat(collector.collect()).isEmpty();
        assertThat(collector.collect()).isEmpty();

        assertThat(eventMessages("source_failure")).containsExactly(
                name + "/best: first is down (last good reading: never)",
                name + "/fallback: NullPointerException (last good reading: never)");
    }

    @Test
    void aSourceThatIsNotSetUpIsSkippedQuietly() {
        best.available = false;
        fallback.available = false;

        assertThat(collector.collect()).isEmpty();
        assertThat(collector.collect()).isEmpty();

        assertThat(best.reads).isZero();
        assertThat(eventMessages("source_failure")).isEmpty();
        assertThat(collector.status()).extracting(ProviderCollector.SourceStatus::state)
                .containsOnly(ProviderCollector.State.ABSENT);
    }

    @Test
    void aSourceWithNothingToReportLetsTheNextOneAnswer() {
        best.readings = List.of();

        assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.LOGS);
        assertThat(eventMessages("source_failure")).isEmpty();
        assertThat(collector.status().get(0).lastGoodAt()).isNull();
    }

    @Test
    void mapsReadingsToThePlansWindowsByKindOrLength() {
        Instant reset = Instant.parse("2026-11-30T05:00:00Z");
        best.readings = List.of(
                new WindowReading(null, 300, 12.5, reset, null),        // no kind: matched by its 300 minutes
                new WindowReading("seven_day", 10080, 140, null, null), // over 100 is capped
                new WindowReading("seven_day_opus", null, 3, null, null)); // not in plans.yaml: dropped

        assertThat(collector.collect()).containsExactly(
                new NewUsageSample("test-plan.five_hour", null, 12.5, reset, SampleSource.CLI, null),
                new NewUsageSample("test-plan.seven_day", null, 100, null, SampleSource.CLI, null));
    }

    @Test
    void anUnchangedLogReadingIsNotStoredTwice() {
        Instant written = Instant.parse("2026-11-30T03:50:42.053Z");
        best.readings = List.of(new WindowReading("five_hour", 300, 12.5, null, written));

        assertThat(collector.collect()).hasSize(1);
        assertThat(collector.collect()).isEmpty();
        assertThat(fallback.reads).isZero(); // the best source did answer; the fallback is not needed

        best.readings = List.of(new WindowReading("five_hour", 300, 14, null, written.plusSeconds(60)));
        assertThat(collector.collect()).hasSize(1);
    }

    @Test
    void aLiveReadingInBetweenDoesNotMakeAnUnchangedFallbackReadingNewAgain() {
        // The best source reads "now" (no date); the fallback has a dated reading that does not change.
        Instant posted = Instant.parse("2026-11-30T03:50:42Z");
        fallback.readings = List.of(new WindowReading("five_hour", null, 29, null, posted));

        best.failure = new IllegalStateException("token expired");
        assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.LOGS);

        best.failure = null;
        assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.CLI);

        best.failure = new IllegalStateException("token expired");
        assertThat(collector.collect()).isEmpty();
    }

    @Test
    void aSourceSwitchedOffIsSkippedAndABrokenOneIsForgotten() {
        best.failure = new SourceException("sign-in expired");
        collector.collect();
        assertThat(collector.status().get(0).state()).isEqualTo(ProviderCollector.State.BROKEN);

        collector.setSourceEnabled("best", false, null);
        // Off shows at once, before the next tick, and without the old error.
        ProviderCollector.SourceStatus off = collector.status().get(0);
        assertThat(off.state()).isEqualTo(ProviderCollector.State.OFF);
        assertThat(off.enabled()).isFalse();
        assertThat(off.collectorEnabled()).isTrue();
        assertThat(off.lastError()).isNull();
        assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.LOGS);
        assertThat(best.reads).isEqualTo(1);

        // On again and working: no "recovered" event, since nobody saw it broken in between.
        best.failure = null;
        collector.setSourceEnabled("best", true, null);
        assertThat(collector.status().get(0).state()).isEqualTo(ProviderCollector.State.UNKNOWN);
        assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.CLI);
        assertThat(eventMessages("source_recovered")).isEmpty();
    }

    @Test
    void aCollectorSwitchedOffTriesNothing() {
        collector.setEnabled(false, null);

        assertThat(collector.collect()).isEmpty();
        assertThat(best.reads).isZero();
        assertThat(fallback.reads).isZero();
        assertThat(collector.status()).allSatisfy(status -> {
            assertThat(status.state()).isEqualTo(ProviderCollector.State.OFF);
            assertThat(status.enabled()).isTrue();
            assertThat(status.collectorEnabled()).isFalse();
        });

        collector.setEnabled(true, null);
        assertThat(collector.collect()).hasSize(1);
    }

    @Test
    void aProviderWithoutAPlanCollectsNothing() {
        ProviderCollector noPlan = new ProviderCollector(name, "no-such-provider", List.of(best), plans, windows,
                events, switches, Clock.systemUTC());

        assertThat(noPlan.collect()).isEmpty();
        assertThat(best.reads).isZero();
    }

    /** Events of one type written by this test's collector, oldest first. */
    private List<String> eventMessages(String type) {
        return events.recent(100).stream()
                .filter(e -> e.type().equals(type) && e.message().startsWith(name + "/"))
                .map(EventRepository.Event::message)
                .toList()
                .reversed();
    }
}
