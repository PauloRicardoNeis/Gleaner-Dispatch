package com.gleanerdispatch;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.gleanerdispatch.store.EventRepository;

/**
 * Following the event log ("what happened since event N"), and the subject and actor of the
 * events a client acts on: who paused, which task waits for review.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class EventApiTest {

    private static final Path CONFIG_DIR = TestConfigDir.fresh();

    @DynamicPropertySource
    static void useOwnConfigDir(DynamicPropertyRegistry registry) {
        registry.add("gleaner.config-dir", CONFIG_DIR::toString);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    EventRepository events;

    private long latestId() {
        return events.recent(1).stream().mapToLong(EventRepository.Event::id).findFirst().orElse(0);
    }

    @Test
    void afterGivesWhatCameLaterOldestFirstAndLimitCuts() throws Exception {
        long start = latestId();
        Instant at = Instant.parse("2026-12-07T05:00:00Z");
        events.append(at, "test_a", "first");
        events.append(at, "test_b", "second", EventRepository.Subject.run(7, "some-task"));
        events.append(at, "test_c", "third");

        mvc.perform(get("/api/events").param("after", String.valueOf(start)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].type").value("test_a"))
                .andExpect(jsonPath("$[0].id").value(start + 1))
                .andExpect(jsonPath("$[0].runId").value(nullValue()))
                .andExpect(jsonPath("$[1].type").value("test_b"))
                .andExpect(jsonPath("$[1].runId").value(7))
                .andExpect(jsonPath("$[1].taskId").value("some-task"))
                .andExpect(jsonPath("$[2].type").value("test_c"));

        mvc.perform(get("/api/events").param("after", String.valueOf(start + 1)).param("limit", "1"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].type").value("test_b"));

        mvc.perform(get("/api/events").param("after", String.valueOf(start + 3)))
                .andExpect(jsonPath("$", hasSize(0)));

        // Without "after": newest first, as before.
        mvc.perform(get("/api/events").param("limit", "1"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].type").value("test_c"));
    }

    @Test
    void rejectsANegativeAfterAndAnOversizedLimit() throws Exception {
        mvc.perform(get("/api/events").param("after", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/events").param("limit", "501")).andExpect(status().isBadRequest());
    }

    @Test
    void pauseAndResumeRecordWhoAskedForThem() throws Exception {
        long start = latestId();
        mvc.perform(post("/api/dispatch/pause").header("X-Gleaner-Client", "desktop")).andExpect(status().isOk());
        mvc.perform(post("/api/dispatch/resume")).andExpect(status().isOk());
        mvc.perform(post("/api/dispatch/pause").header("X-Gleaner-Client", "Dashboard")).andExpect(status().isOk());
        mvc.perform(post("/api/dispatch/resume").header("X-Gleaner-Client", "<script>")).andExpect(status().isOk());

        mvc.perform(get("/api/events").param("after", String.valueOf(start)))
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[0].type").value("pause"))
                .andExpect(jsonPath("$[0].actor").value("desktop"))
                .andExpect(jsonPath("$[1].type").value("resume"))
                .andExpect(jsonPath("$[1].actor").value("api"))
                .andExpect(jsonPath("$[2].actor").value("dashboard"))
                // Unknown names are not stored as they are.
                .andExpect(jsonPath("$[3].actor").value("api"));
    }

    @Test
    void aTaskFiledForReviewIsAnEvent() throws Exception {
        long start = latestId();
        mvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content("""
                {"title": "Review the parser", "kind": "chat", "prompt": "Look at the parser."}
                """))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/events").param("after", String.valueOf(start)))
                .andExpect(jsonPath("$[?(@.type == 'task_needs_review')].taskId").value("review-the-parser"))
                .andExpect(jsonPath("$[?(@.type == 'task_needs_review')].message")
                        .value("task 'Review the parser' (review-the-parser) waits for your review"));
    }
}
