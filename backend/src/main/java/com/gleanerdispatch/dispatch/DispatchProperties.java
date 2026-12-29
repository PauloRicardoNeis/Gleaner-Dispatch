package com.gleanerdispatch.dispatch;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code gleaner.dispatch} block of application.yaml. Every setting has a default, so the
 * block can be left out entirely.
 *
 * @param mode                    {@code dry-run} (write down what would run, start nothing) or {@code live}:
 *                                the mode the app starts in until the owner switches it (see {@link ModeSwitch})
 * @param shortWindowMinSpendable a plan's shorter windows (the 5-hour cap inside the weekly one)
 *                                must each have at least this much spendable, in percent of that
 *                                window, or the plan gets no work
 * @param keepDecisions           rows of the decision table older than this are deleted
 * @param overrunCheckInterval    how often the usage of a plan with an active run is read, to
 *                                see whether the run costs more than expected
 * @param overrunFactor           a run is stopped when the plan's longest window has risen by
 *                                more than this many times the run's estimate since it started
 * @param estimateMinRuns         past runs needed before measured costs change a task's
 *                                estimate; the owner's own guess then counts as this many runs
 * @param maxSpawnedTasks         the most follow-up tasks one run of a template may file
 */
@ConfigurationProperties("gleaner.dispatch")
public record DispatchProperties(
        @DefaultValue("dry-run") DispatchMode mode,
        @DefaultValue("10") double shortWindowMinSpendable,
        @DefaultValue("P14D") Duration keepDecisions,
        @DefaultValue("PT2M") Duration overrunCheckInterval,
        @DefaultValue("1.5") double overrunFactor,
        @DefaultValue("3") int estimateMinRuns,
        @DefaultValue("5") int maxSpawnedTasks) {

    public DispatchProperties {
        if (overrunFactor <= 0) {
            throw new IllegalArgumentException("gleaner.dispatch.overrun-factor must be above 0, got " + overrunFactor);
        }
        if (estimateMinRuns < 1) {
            throw new IllegalArgumentException("gleaner.dispatch.estimate-min-runs must be at least 1, got " + estimateMinRuns);
        }
        if (maxSpawnedTasks < 0) {
            throw new IllegalArgumentException("gleaner.dispatch.max-spawned-tasks must not be negative, got " + maxSpawnedTasks);
        }
    }
}
