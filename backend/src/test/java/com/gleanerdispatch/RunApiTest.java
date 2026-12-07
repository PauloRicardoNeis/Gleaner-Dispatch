package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.time.Duration;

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

import com.gleanerdispatch.runner.RunnerFixtures;
import com.jayway.jsonpath.JsonPath;

/**
 * The run endpoints, with the real runner and the fake {@code claude}. All tests share one
 * plan, so every test waits for its runs to end before it returns.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class RunApiTest {

    private static final Duration PATIENCE = Duration.ofSeconds(90);
    private static final Path CONFIG_DIR = TestConfigDir.fresh();
    private static final Path WORK_DIR = RunnerFixtures.tempDir("run-api-");
    private static final Path REPO = RunnerFixtures.newRepo(WORK_DIR);

    @DynamicPropertySource
    static void useOwnFoldersAndTheFakeClaude(DynamicPropertyRegistry registry) {
        registry.add("gleaner.config-dir", CONFIG_DIR::toString);
        registry.add("gleaner.data-dir", () -> WORK_DIR.resolve("data").toString());
        RunnerFixtures.register(registry, "gleaner.runner.claude-code.command", RunnerFixtures.fakeClaude());
        RunnerFixtures.register(registry, "gleaner.runner.gh-command", RunnerFixtures.missingProgram(WORK_DIR, "no-such-gh"));
        registry.add("gleaner.runner.kill-grace", () -> "PT2S");
    }

    @Autowired
    MockMvc mvc;

    @Test
    void runNowStartsATaskAndTheRunCanBeFollowed() throws Exception {
        fileTask("try-it", "Add a file.");

        String body = mvc.perform(post("/api/tasks/try-it/run-now"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taskId").value("try-it"))
                .andExpect(jsonPath("$.executorId").value("claude-code-local"))
                .andExpect(jsonPath("$.planId").value("test-plan"))
                .andExpect(jsonPath("$.prompt").value("Add a file."))
                // Started by hand, and the run says so.
                .andExpect(jsonPath("$.trigger").value("RUN_NOW"))
                .andExpect(jsonPath("$.usageBefore", hasSize(2)))
                .andExpect(jsonPath("$.usageBefore[0].windowId").value("test-plan.five_hour"))
                .andReturn().getResponse().getContentAsString();
        int id = JsonPath.read(body, "$.id");
        String branch = JsonPath.read(body, "$.branch");
        assertThat(branch).isEqualTo("gleaner/try-it-" + id);

        awaitStatus(id, "SUCCEEDED");

        mvc.perform(get("/api/runs/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.resultLink").value(branch))
                .andExpect(jsonPath("$.exitCode").value(0))
                .andExpect(jsonPath("$.message").value(containsString("1 commit(s) on branch " + branch)))
                .andExpect(jsonPath("$.startedAt").isNotEmpty())
                .andExpect(jsonPath("$.endedAt").isNotEmpty())
                .andExpect(jsonPath("$.usageAfter", hasSize(2)));
        mvc.perform(get("/api/tasks/try-it")).andExpect(jsonPath("$.status").value("DONE"));

        mvc.perform(get("/api/runs/" + id + "/transcript"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/plain")))
                .andExpect(content().string(containsString("\"event\":\"agent_start\"")))
                .andExpect(content().string(containsString("\"type\":\"result\"")));

        mvc.perform(get("/api/runs").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(id));
        mvc.perform(get("/api/runs")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(id));

        mvc.perform(get("/api/events")).andExpect(jsonPath("$[?(@.type == 'run_started')].message")
                .value(org.hamcrest.Matchers.hasItem(containsString("task 'try-it' on claude-code-local (plan test-plan), run-now"))));
    }

    @Test
    void runNowCanNameAnExecutorAndRefusesWhatCannotRun() throws Exception {
        fileTask("for-codex", "Add a file.");

        String body = mvc.perform(post("/api/tasks/for-codex/run-now").contentType(MediaType.APPLICATION_JSON).content("""
                {"executorId": "codex-local"}
                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.executorId").value("codex-local"))
                .andReturn().getResponse().getContentAsString();
        int id = JsonPath.read(body, "$.id");
        awaitStatus(id, "FAILED");
        mvc.perform(get("/api/runs/" + id)).andExpect(jsonPath("$.message")
                .value(containsString("Could not start 'no-such-codex'")));
        mvc.perform(get("/api/tasks/for-codex")).andExpect(jsonPath("$.status").value("FAILED"));

        // Failed, so not ready: a second try needs a resume first.
        mvc.perform(post("/api/tasks/for-codex/run-now"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("it is failed (must be ready)")));

        fileTask("other", "Add a file.");
        mvc.perform(post("/api/tasks/other/run-now").contentType(MediaType.APPLICATION_JSON).content("""
                {"executorId": "no-such-executor"}
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("Unknown executor 'no-such-executor'")));
        mvc.perform(get("/api/tasks/other")).andExpect(jsonPath("$.status").value("READY"));
        mvc.perform(post("/api/tasks/nope/run-now")).andExpect(status().isNotFound());
    }

    @Test
    void aRunningRunBlocksItsPlanUntilItIsCancelled() throws Exception {
        fileTask("sleeper", "FAKE_SLEEP");
        fileTask("waiting", "Add a file.");

        String body = mvc.perform(post("/api/tasks/sleeper/run-now").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int id = JsonPath.read(body, "$.id");

        mvc.perform(post("/api/tasks/waiting/run-now"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("Plan 'test-plan' already has an active run")));
        mvc.perform(get("/api/tasks/waiting")).andExpect(jsonPath("$.status").value("READY"));

        mvc.perform(post("/api/runs/" + id + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
        awaitStatus(id, "CANCELLED");
        mvc.perform(get("/api/tasks/sleeper")).andExpect(jsonPath("$.status").value("FAILED"));

        mvc.perform(post("/api/runs/" + id + "/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("already over (cancelled)")));
    }

    @Test
    void unknownRunsAreNotFound() throws Exception {
        mvc.perform(get("/api/runs/987654"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Unknown run 987654."));
        mvc.perform(get("/api/runs/987654/transcript")).andExpect(status().isNotFound());
        mvc.perform(post("/api/runs/987654/cancel")).andExpect(status().isNotFound());
    }

    /** Files a code task on the test repository that is ready at once. */
    private void fileTask(String id, String prompt) throws Exception {
        mvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content("""
                {"id": "%s", "title": "Task %s", "kind": "code", "prompt": "%s", "delivery": "branch",
                 "workspace": {"repo": "%s", "baseBranch": "main"}, "needsReview": false}
                """.formatted(id, id, prompt, REPO.toString().replace('\\', '/'))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"));
    }

    private void awaitStatus(int id, String expected) {
        await().atMost(PATIENCE).pollInterval(Duration.ofMillis(100)).untilAsserted(() ->
                mvc.perform(get("/api/runs/" + id)).andExpect(jsonPath("$.status").value(expected)));
    }
}
