package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.gleanerdispatch.scheduler.MainLoop;
import com.gleanerdispatch.store.EventRepository;

/**
 * Both collectors switched on, on a computer with no Claude Code sign-in and no Codex: the
 * app must start, tick without a single {@code source_failure}, and show the sources as absent.
 */
@SpringBootTest(properties = {
        "gleaner.collectors.claude.enabled=true",
        "gleaner.collectors.claude.credentials-file=build/no-such-folder/.credentials.json",
        "gleaner.collectors.claude.keychain-service=",
        "gleaner.collectors.claude.base-url=http://127.0.0.1:9",
        "gleaner.collectors.codex.enabled=true",
        "gleaner.collectors.codex.binary=build/no-such-folder/codex",
        "gleaner.collectors.codex.home=build/no-such-folder/codex-home"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class CollectorsWiringTest {

    @Autowired
    List<UsageCollector> collectors;

    @Autowired
    MainLoop mainLoop;

    @Autowired
    EventRepository events;

    @Autowired
    MockMvc mvc;

    @Test
    void collectorsWithoutASignInStayQuiet() throws Exception {
        assertThat(collectors).extracting(UsageCollector::name).containsExactlyInAnyOrder("claude", "codex");

        mainLoop.tick();
        mainLoop.tick();

        assertThat(events.recent(100))
                .filteredOn(e -> e.message().startsWith("claude/") || e.message().startsWith("codex/"))
                .isEmpty();
        assertThat(events.latestOfType("tick")).hasValueSatisfying(
                e -> assertThat(e.message()).isEqualTo("2 collector(s), 0 sample(s) stored, 0 failure(s)"));
        // The test plan's provider is anthropic, so the Claude source was looked at; there is no openai plan.
        mvc.perform(get("/api/collectors"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.collector == 'claude')].source").value(
                        org.hamcrest.Matchers.contains("oauth-usage", "statusline")))
                .andExpect(jsonPath("$[?(@.collector == 'claude')].state").value(
                        org.hamcrest.Matchers.contains("ABSENT", "ABSENT")))
                .andExpect(jsonPath("$[?(@.collector == 'codex')].source").value(
                        org.hamcrest.Matchers.contains("app-server", "session-logs")));
    }
}
