package com.gleanerdispatch;

import static org.hamcrest.Matchers.hasSize;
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

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class UsageApiTest {

    @Autowired
    MockMvc mvc;

    @Test
    void windowsComeFromPlansYaml() throws Exception {
        mvc.perform(get("/api/usage/windows"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value("test-plan.five_hour"))
                .andExpect(jsonPath("$[0].lengthMinutes").value(300))
                .andExpect(jsonPath("$[1].id").value("test-plan.seven_day"));
    }

    @Test
    void recordsAndListsSamplesOldestFirst() throws Exception {
        postSample("""
                {"windowId": "test-plan.five_hour", "usedPercent": 40, "takenAt": "2026-11-30T02:00:00Z",
                 "resetsAt": "2026-11-30T05:00:00Z"}
                """)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.source").value("MANUAL"));
        postSample("""
                {"windowId": "test-plan.five_hour", "usedPercent": 12.5, "takenAt": "2026-11-30T01:00:00Z",
                 "source": "OAUTH_USAGE", "note": "first reading"}
                """)
                .andExpect(status().isCreated());

        mvc.perform(get("/api/usage/windows/test-plan.five_hour/samples"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].usedPercent").value(12.5))
                .andExpect(jsonPath("$[0].source").value("OAUTH_USAGE"))
                .andExpect(jsonPath("$[0].note").value("first reading"))
                .andExpect(jsonPath("$[1].usedPercent").value(40.0))
                .andExpect(jsonPath("$[1].resetsAt").value("2026-11-30T05:00:00Z"));

        mvc.perform(get("/api/usage/windows/test-plan.five_hour/samples").param("since", "2026-11-30T01:30:00Z"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].usedPercent").value(40.0));
    }

    @Test
    void samplesWithoutTimeAreStampedNow() throws Exception {
        postSample("""
                {"windowId": "test-plan.seven_day", "usedPercent": 3}
                """)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.takenAt").isNotEmpty());
    }

    @Test
    void rejectsUnknownWindow() throws Exception {
        postSample("""
                {"windowId": "nope.five_hour", "usedPercent": 10}
                """)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("nope.five_hour")));
    }

    @Test
    void rejectsPercentOutOfRange() throws Exception {
        postSample("""
                {"windowId": "test-plan.five_hour", "usedPercent": 120}
                """)
                .andExpect(status().isBadRequest());
    }

    @Test
    void statusShowsLatestReadingPerWindow() throws Exception {
        postSample("""
                {"windowId": "test-plan.five_hour", "usedPercent": 10, "takenAt": "2026-11-30T01:00:00Z"}
                """);
        postSample("""
                {"windowId": "test-plan.five_hour", "usedPercent": 25, "takenAt": "2026-11-30T02:00:00Z"}
                """);

        mvc.perform(get("/api/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app").value("gleaner-dispatch"))
                .andExpect(jsonPath("$.version").isNotEmpty())
                .andExpect(jsonPath("$.pid").value(ProcessHandle.current().pid()))
                .andExpect(jsonPath("$.configDir").isNotEmpty())
                .andExpect(jsonPath("$.dataDir").isNotEmpty())
                .andExpect(jsonPath("$.plans", hasSize(1)))
                .andExpect(jsonPath("$.plans[0].plan.id").value("test-plan"))
                .andExpect(jsonPath("$.plans[0].windows[0].latest.usedPercent").value(25.0))
                .andExpect(jsonPath("$.plans[0].windows[1].latest").doesNotExist());
    }

    private org.springframework.test.web.servlet.ResultActions postSample(String json) throws Exception {
        return mvc.perform(post("/api/usage/samples").contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
