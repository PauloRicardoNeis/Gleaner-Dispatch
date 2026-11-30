package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import com.gleanerdispatch.runner.collectors.UsageCollector;
import com.gleanerdispatch.scheduler.MainLoop;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageService;

@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class MainLoopTest {

    @TestConfiguration
    static class FakeCollectors {

        @Bean
        UsageCollector workingCollector() {
            return new UsageCollector() {
                public String name() {
                    return "fake";
                }

                public List<NewUsageSample> collect() {
                    return List.of(new NewUsageSample("test-plan.five_hour", null, 33, null, SampleSource.OAUTH_USAGE, null));
                }
            };
        }

        @Bean
        UsageCollector brokenCollector() {
            return new UsageCollector() {
                public String name() {
                    return "broken";
                }

                public List<NewUsageSample> collect() throws Exception {
                    throw new java.io.IOException("provider offline");
                }
            };
        }
    }

    @Autowired
    MainLoop mainLoop;

    @Autowired
    UsageService usage;

    @Autowired
    EventRepository events;

    @Test
    void tickStoresSamplesAndLogsFailuresWithoutStopping() {
        mainLoop.tick();

        assertThat(usage.latest("test-plan.five_hour")).hasValueSatisfying(s -> {
            assertThat(s.usedPercent()).isEqualTo(33);
            assertThat(s.source()).isEqualTo(SampleSource.OAUTH_USAGE);
        });
        assertThat(events.latestOfType("source_failure"))
                .hasValueSatisfying(e -> assertThat(e.message()).isEqualTo("broken: provider offline"));
        assertThat(events.latestOfType("tick"))
                .hasValueSatisfying(e -> assertThat(e.message()).isEqualTo("2 collector(s), 1 sample(s) stored, 1 failure(s)"));
    }
}
