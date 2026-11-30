package com.gleanerdispatch.dispatch;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code gleaner.dispatch} block of application.yaml. Every setting has a default, so the
 * block can be left out entirely.
 *
 * @param mode                    {@code dry-run} (write down what would run, start nothing) or {@code live}
 * @param shortWindowMinSpendable a plan's shorter windows (the 5-hour cap inside the weekly one)
 *                                must each have at least this much spendable, in percent of that
 *                                window, or the plan gets no work
 * @param keepDecisions           rows of the decision table older than this are deleted
 */
@ConfigurationProperties("gleaner.dispatch")
public record DispatchProperties(
        @DefaultValue("dry-run") DispatchMode mode,
        @DefaultValue("10") double shortWindowMinSpendable,
        @DefaultValue("P14D") Duration keepDecisions) {
}
