package com.gleanerdispatch;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point. Starting this class starts the whole backend as one long-running process:
 * the REST API keeps listening, and the scheduler ticks every 15 minutes.
 */
@SpringBootApplication
@EnableScheduling
public class GleanerDispatchApplication {

    public static void main(String[] args) {
        SpringApplication.run(GleanerDispatchApplication.class, args);
    }

    /** The app reads "now" from this clock, so tests can fix the time. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
