package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.gleanerdispatch.api.ClaudeStatusLineController;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;

/**
 * The second Claude source end to end: Claude Code's status line command posts its JSON, and
 * with no Claude Code sign-in on this computer (so the OAuth source is absent) the collector
 * reads the posted rate limits instead. The posted object is a recorded one; the clock is fixed an
 * hour before its first reset, so its windows are open.
 */
@SpringBootTest(properties = {
        "gleaner.collectors.claude.enabled=true",
        "gleaner.collectors.claude.credentials-file=build/no-such-folder/.credentials.json",
        "gleaner.collectors.claude.keychain-service=",
        "gleaner.collectors.claude.base-url=http://127.0.0.1:9"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
// A fresh backend per test: the kept status line and the collector's memory must not leak between them.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ClaudeStatusLineApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ClaudeStatusLine statusLine;

    @Autowired
    @Qualifier("claudeCollector")
    ProviderCollector claude;

    /** An hour before the fixture's first reset (1796014800 = 2026-11-30T05:00:00Z). */
    static final Instant NOW = Instant.parse("2026-11-30T04:00:00Z");

    @TestConfiguration
    static class FixedTime {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    private static String recordedStatusLine() throws Exception {
        return ClaudeCollectorTest.fixture("claude-statusline.json");
    }

    /** A JSON object of exactly {@code bytes} bytes in UTF-8, padded with {@code filler}. */
    private static byte[] paddedTo(int bytes, String filler) {
        String start = "{\"pad\": \"";
        String end = "\"}";
        int fillerBytes = filler.getBytes(StandardCharsets.UTF_8).length;
        int room = bytes - start.length() - end.length();
        assertThat(room % fillerBytes).isZero();
        byte[] body = (start + filler.repeat(room / fillerBytes) + end).getBytes(StandardCharsets.UTF_8);
        assertThat(body).hasSize(bytes);
        return body;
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
    void theSizeLimitCountsBytesNotCharacters() throws Exception {
        int limit = ClaudeStatusLineController.STATUS_LINE_LIMIT;
        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content(paddedTo(limit, "x")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content(paddedTo(limit + 1, "x")))
                .andExpect(status().isContentTooLarge());
        // Two bytes per character: far fewer characters than the limit, but more bytes.
        byte[] wide = paddedTo(limit + 1, "é");
        assertThat(new String(wide, StandardCharsets.UTF_8).length()).isLessThan(limit);
        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content(wide))
                .andExpect(status().isContentTooLarge());
    }

    @Test
    void acceptsTheByteOrderMarkWindowsPowerShellPutsInFront() throws Exception {
        byte[] json = recordedStatusLine().getBytes(StandardCharsets.UTF_8);
        byte[] withMark = new byte[json.length + 3];
        withMark[0] = (byte) 0xEF;
        withMark[1] = (byte) 0xBB;
        withMark[2] = (byte) 0xBF;
        System.arraycopy(json, 0, withMark, 3, json.length);

        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content(withMark))
                .andExpect(status().isOk())
                .andExpect(content().string("Gleaner · 5h 24% · 7d 41%"));
    }

    @Test
    void aWindowWithAnImpossibleResetTimeIsSkippedAndTheRestKept() throws Exception {
        mvc.perform(post("/api/collectors/claude/statusline").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"rate_limits": {"five_hour": {"used_percentage": 23, "resets_at": 1796014800},
                                  "seven_day": {"used_percentage": 50, "resets_at": -9223372036854775808}}}"""))
                .andExpect(status().isOk())
                .andExpect(content().string("Gleaner · 5h 23%"));
    }

    @Test
    void refusesWhatAWebPageCouldSendWithoutAPreflight() throws Exception {
        // Its windows are open at the test's clock, so the post would be kept if it got through.
        String body = recordedStatusLine();
        assertThat(ClaudeStatusLine.parse(CollectorJson.MAPPER.readTree(body), NOW)).hasSize(2);
        ClaudeStatusLine.Snapshot before = statusLine.latest();
        for (MediaType simple : new MediaType[] {MediaType.TEXT_PLAIN, MediaType.APPLICATION_FORM_URLENCODED,
                MediaType.MULTIPART_FORM_DATA}) {
            mvc.perform(post("/api/collectors/claude/statusline").contentType(simple).content(body))
                    .andExpect(status().isUnsupportedMediaType());
        }
        assertThat(statusLine.latest()).isSameAs(before);
    }
}
