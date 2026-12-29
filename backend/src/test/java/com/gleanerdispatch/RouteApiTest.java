package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.ResultActions;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.store.EventRepository;

/**
 * Editing routes and executors through the API: the change lands in routes.yaml, in place, and
 * the backlog uses it at once. The class has its own copy of the config folder; every test
 * starts from the same routes.yaml and puts it back afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class RouteApiTest {

    private static final Path CONFIG_DIR = TestConfigDir.fresh();
    private static final Path ROUTES = CONFIG_DIR.resolve("routes.yaml");

    private static final String FILE = """
            # Test executors and routes. This note must survive every edit.
            executors:
              - id: claude-code-local
                plan: test-plan            # the one plan of the tests
                type: claude_code
                skills: [code, chat]
              - id: codex-local
                plan: test-plan
                type: codex
                location: local
                skills: [code]
                model: gpt-test

            routes:
              - id: code-default           # default for kind: code
                name: Code tasks
                executors: [claude-code-local, codex-local]
              - id: chat-default
                executors:
                  - claude-code-local
            """;

    static {
        write(FILE);
    }

    @DynamicPropertySource
    static void useOwnConfigDir(DynamicPropertyRegistry registry) {
        registry.add("gleaner.config-dir", CONFIG_DIR::toString);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    BacklogService backlog;

    @Autowired
    EventRepository events;

    @BeforeEach
    void startFromTheSameFile() {
        write(FILE);
        backlog.sync();
    }

    @AfterEach
    void putTheFileBack() {
        write(FILE);
        backlog.sync();
    }

    @Test
    void aRouteTriesItsExecutorsInTheNewOrder() throws Exception {
        patchJson("/api/routes/code-default", """
                {"executorIds": ["codex-local", "claude-code-local"]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("code-default"))
                .andExpect(jsonPath("$.name").value("Code tasks"))
                .andExpect(jsonPath("$.executors[*].id", contains("codex-local", "claude-code-local")));

        assertThat(read()).isEqualTo(FILE.replace("[claude-code-local, codex-local]", "[codex-local, claude-code-local]"));
        assertThat(backlog.route("code-default").executors()).extracting(Executor::id)
                .containsExactly("codex-local", "claude-code-local");
        mvc.perform(get("/api/routes"))
                .andExpect(jsonPath("$[?(@.id == 'code-default')].executors[0].id").value("codex-local"));

        EventRepository.Event event = events.latestOfType("settings").orElseThrow();
        assertThat(event.message()).isEqualTo("route code-default changed: executors [claude-code-local, codex-local] "
                + "to [codex-local, claude-code-local]");
        assertThat(event.actor()).isEqualTo("dashboard");
    }

    @Test
    void aRouteGetsANameAndAnotherExecutor() throws Exception {
        patchJson("/api/routes/chat-default", """
                {"name": "Chat tasks", "executorIds": ["claude-code-local", "codex-local"]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Chat tasks"))
                .andExpect(jsonPath("$.executors[*].id", contains("claude-code-local", "codex-local")));

        // The list keeps one entry per line; the name, which was not there, goes under it.
        assertThat(read()).isEqualTo(FILE.replace("""
                      - claude-code-local
                """, """
                      - claude-code-local
                      - codex-local
                    name: Chat tasks
                """));
    }

    @Test
    void anExecutorChangesItsSkillsAndGoesBackToTheDefaultModel() throws Exception {
        patchJson("/api/executors/codex-local", """
                {"skills": ["Code", "chat"], "model": ""}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("codex-local"))
                .andExpect(jsonPath("$.skills", contains("code", "chat")))
                .andExpect(jsonPath("$.model").doesNotExist());

        assertThat(read()).isEqualTo(FILE.replace("skills: [code]\n    model: gpt-test\n", "skills: [code, chat]\n"));

        patchJson("/api/executors/claude-code-local", """
                {"model": "opus"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.model").value("opus"));
        assertThat(read()).contains("    skills: [code, chat]\n    model: opus\n  - id: codex-local");
        mvc.perform(get("/api/executors"))
                .andExpect(jsonPath("$[?(@.id == 'claude-code-local')].model").value("opus"));
    }

    @Test
    void whatBreaksARuleChangesNothing() throws Exception {
        patchJson("/api/routes/code-default", """
                {"executorIds": ["claude-code-local", "no-such-executor"]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("route 'code-default' lists unknown executor(s) [no-such-executor]"));
        patchJson("/api/routes/code-default", """
                {"executorIds": []}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("route 'code-default' needs at least one executor"));
        patchJson("/api/routes/code-default", """
                {"executorIds": ["codex-local", "codex-local"]}""")
                .andExpect(status().isBadRequest());
        patchJson("/api/routes/no-such-route", """
                {"name": "x"}""")
                .andExpect(status().isNotFound());
        patchJson("/api/executors/codex-local", """
                {"planId": "no-such-plan"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("which is not in plans.yaml")));
        patchJson("/api/executors/codex-local", """
                {"skills": ["juggling"]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("skills must be one of code, chat, asset")));
        patchJson("/api/executors/no-such-executor", """
                {"model": "x"}""")
                .andExpect(status().isNotFound());

        assertThat(read()).isEqualTo(FILE);
    }

    @Test
    void aFileWithAMistakeIsNotOverwritten() throws Exception {
        String broken = FILE.replace("type: codex", "type: abacus");
        write(broken);

        patchJson("/api/routes/code-default", """
                {"name": "x"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("routes.yaml has a mistake")));

        assertThat(read()).isEqualTo(broken);
    }

    private ResultActions patchJson(String path, String json) throws Exception {
        return mvc.perform(patch(path).contentType(MediaType.APPLICATION_JSON).content(json)
                .header("X-Gleaner-Client", "dashboard"));
    }

    private static String read() throws IOException {
        return Files.readString(ROUTES);
    }

    private static void write(String text) {
        try {
            Files.writeString(ROUTES, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
