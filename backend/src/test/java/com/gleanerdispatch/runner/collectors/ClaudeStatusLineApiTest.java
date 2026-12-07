package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;

/**
 * The second Claude source end to end: Claude Code's status line command posts its JSON, and
 * with no Claude Code sign-in on this computer (so the OAuth source is absent) the collector
 * reads the posted rate limits instead. The posted object is a recorded one with its reset times
 * moved to an hour from now.
 */
@SpringBootTest(properties = {
        "gleaner.collectors.claude.enabled=true",
        "gleaner.collectors.claude.credentials-file=build/no-such-folder/.credentials.json",
        "gleaner.collectors.claude.keychain-service=",
        "gleaner.collectors.claude.base-url=http://127.0.0.1:9"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class ClaudeStatusLineApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ClaudeStatusLine statusLine;

    @Autowired
    @Qualifier("claudeCollector")
    ProviderCollector claude;

    @Autowired
    Clock clock;

    private String recordedStatusLine() throws Exception {
        long inAnHour = clock.instant().getEpochSecond() + 3600;
        return ClaudeCollectorTest.fixture("claude-statusline.json")
                .replace("1796014800", Long.toString(inAnHour))
                .replace("1796385600", Long.toString(inAnHour + 86400));
    }

    @Test
    void postedRateLimitsBecomeSamplesOnceWhenTheSignInIsMissing() throws Exception {
        assertThat(claude.collect()).isEmpty();

        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content(recordedStatusLine()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string("Gleaner · 5h 24% · 7d 41%"));

        List<NewUsageSample> samples = claude.collect();
        assertThat(samples).extracting(NewUsageSample::windowId)
                .containsExactly("test-plan.five_hour", "test-plan.seven_day");
        assertThat(samples).extracting(NewUsageSample::source).containsOnly(SampleSource.STATUSLINE);
        assertThat(samples).extracting(NewUsageSample::usedPercent).containsExactly(23.5, 41.2);
        // The same post is not stored again on the next tick.
        assertThat(claude.collect()).isEmpty();
    }

    @Test
    void refusesWhatIsNotAStatusLine() throws Exception {
        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content("not json"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pad\": \"" + "x".repeat(300 * 1024) + "\"}"))
                .andExpect(status().isContentTooLarge());
        // A status line without rate limits (an API-key session) is fine: just the name.
        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\": {\"display_name\": \"Opus\"}}"))
                .andExpect(status().isOk())
                .andExpect(content().string("Gleaner"));
    }

    @Test
    void refusesWhatAWebPageCouldSendWithoutAPreflight() throws Exception {
        String body = ClaudeCollectorTest.fixture("claude-statusline.json");
        ClaudeStatusLine.Snapshot before = statusLine.latest();
        for (MediaType simple : new MediaType[] {MediaType.TEXT_PLAIN, MediaType.APPLICATION_FORM_URLENCODED,
                MediaType.MULTIPART_FORM_DATA}) {
            mvc.perform(post("/api/collectors/claude/statusline").contentType(simple).content(body))
                    .andExpect(status().isUnsupportedMediaType());
        }
        assertThat(statusLine.latest()).isSameAs(before);
    }
}
