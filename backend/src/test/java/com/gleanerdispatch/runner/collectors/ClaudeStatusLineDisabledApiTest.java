package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * With {@code statusline-enabled: false} the status line endpoint is not there (404) and a post
 * keeps nothing, while the Claude collector itself still runs on its first source.
 */
@SpringBootTest(properties = {
        "gleaner.collectors.claude.enabled=true",
        "gleaner.collectors.claude.statusline-enabled=false",
        "gleaner.collectors.claude.credentials-file=build/no-such-folder/.credentials.json",
        "gleaner.collectors.claude.keychain-service=",
        "gleaner.collectors.claude.base-url=http://127.0.0.1:9"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class ClaudeStatusLineDisabledApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ClaudeStatusLine statusLine;

    @Test
    void aPostIsRefusedAndNothingIsKept() throws Exception {
        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content(ClaudeCollectorTest.fixture("claude-statusline.json")))
                .andExpect(status().isNotFound());
        assertThat(statusLine.latest()).isNull();

        // The collectors' status is still served, and the Claude collector has no status line source.
        mvc.perform(get("/api/collectors"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.collector == 'claude')].source").value(
                        org.hamcrest.Matchers.contains("cli-usage", "oauth-usage")));
    }
}
