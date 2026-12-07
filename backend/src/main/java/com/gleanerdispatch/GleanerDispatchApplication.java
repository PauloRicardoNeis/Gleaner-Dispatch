package com.gleanerdispatch;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.gleanerdispatch.cli.GleanerCli;

/**
 * Entry point. Starting this class starts the whole backend as one long-running process:
 * the REST API keeps listening, and the scheduler ticks every 15 minutes.
 */
@SpringBootApplication
@EnableScheduling
public class GleanerDispatchApplication {

    public static void main(String[] args) {
        // "gleaner status" and friends only ask a running backend over HTTP, so they skip Spring (see docs/cli.md).
        if (GleanerCli.handles(args)) {
            System.exit(GleanerCli.run(args));
        }
        if (StdinWatch.wanted(System.getenv(StdinWatch.VARIABLE))) {
            // Started by the desktop app: end when it goes away (see StdinWatch). System.exit runs
            // Spring's shutdown hook, which stops running agents and closes the database.
            StdinWatch.start(System.in, () -> {
                System.err.println("Standard input closed: the app that started Gleaner Dispatch is gone; shutting down.");
                System.exit(0);
            });
        }
        SpringApplication.run(GleanerDispatchApplication.class, args);
    }

    /** The app reads "now" from this clock, so tests can fix the time. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
