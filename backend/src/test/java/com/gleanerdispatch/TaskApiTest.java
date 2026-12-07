package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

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
import com.gleanerdispatch.backlog.NewTask;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskStatus;

/**
 * The task endpoints. The tests share one copy of the test config folder and one database,
 * so each test files tasks under its own ids.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class TaskApiTest {

    private static final Path CONFIG_DIR = TestConfigDir.fresh();

    @DynamicPropertySource
    static void useOwnConfigDir(DynamicPropertyRegistry registry) {
        registry.add("gleaner.config-dir", CONFIG_DIR::toString);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    BacklogService backlog;

    @Test
    void listsTasksFromYamlWithFilters() throws Exception {
        mvc.perform(get("/api/tasks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == 'tests-billing-module')].status").value("READY"))
                .andExpect(jsonPath("$[?(@.id == 'tests-billing-module')].workspace.baseBranch").value("main"))
                .andExpect(jsonPath("$[?(@.id == 'tests-billing-module')].estimate.costPercent").value(6.0))
                .andExpect(jsonPath("$[?(@.id == 'tests-billing-module')].delivery").value("PULL_REQUEST"));

        mvc.perform(get("/api/tasks").param("tier", "evergreen"))
                .andExpect(jsonPath("$[*].id", not(hasItem("tests-billing-module"))))
                .andExpect(jsonPath("$[?(@.id == 'coverage-analysis')].every").value("PT168H"))
                .andExpect(jsonPath("$[?(@.id == 'coverage-analysis')].spawn.routeId").value("code-default"))
                .andExpect(jsonPath("$[?(@.id == 'coverage-analysis')].spawn.needsReview").value(true));

        mvc.perform(get("/api/tasks").param("status", "running")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/tasks").param("status", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("status must be one of needs_review, ready")));

        mvc.perform(get("/api/tasks/coverage-analysis"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Analyse test coverage in my-app"));
        mvc.perform(get("/api/tasks/nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(containsString("nope")));
    }

    @Test
    void anAgentFilesATaskAndTheOwnerApprovesIt() throws Exception {
        postTask("""
                {"title": "Investigate the flaky login test", "kind": "code", "tier": "backlog", "rank": 30,
                 "prompt": "Find out why LoginTest fails one run in ten.\\nWrite down what you find.",
                 "workspace": {"repo": "~/code/my-app"}, "delivery": "pull_request",
                 "estimate": {"costPercent": 4, "maxMinutes": 40}}
                """)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/tasks/investigate-the-flaky-login-test"))
                .andExpect(jsonPath("$.id").value("investigate-the-flaky-login-test"))
                .andExpect(jsonPath("$.status").value("NEEDS_REVIEW"))
                .andExpect(jsonPath("$.needsReview").value(true))
                .andExpect(jsonPath("$.source").value("API"))
                .andExpect(jsonPath("$.routeId").value("code-default"))
                .andExpect(jsonPath("$.workspace.baseBranch").value("main"))
                .andExpect(jsonPath("$.estimate.maxMinutes").value(40))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());

        // The YAML file is the source of truth, also for tasks filed through the API.
        String file = Files.readString(CONFIG_DIR.resolve("tasks/investigate-the-flaky-login-test.yaml"));
        assertThat(file).contains("title: Investigate the flaky login test")
                .contains("prompt: |\n  Find out why LoginTest fails one run in ten.\n  Write down what you find.\n")
                .contains("cost_percent: 4.0")
                .contains("needs_review: true")
                .contains("source: api");

        mvc.perform(get("/api/tasks").param("status", "needs_review"))
                .andExpect(jsonPath("$[*].id", hasItem("investigate-the-flaky-login-test")));

        mvc.perform(post("/api/tasks/investigate-the-flaky-login-test/approve"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));
        mvc.perform(post("/api/tasks/investigate-the-flaky-login-test/approve"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("it is ready (must be needs_review)")));
        mvc.perform(get("/api/tasks").param("status", "needs_review"))
                .andExpect(jsonPath("$[*].id", not(hasItem("investigate-the-flaky-login-test"))));

        mvc.perform(post("/api/tasks/investigate-the-flaky-login-test/pause")).andExpect(jsonPath("$.status").value("PAUSED"));
        mvc.perform(post("/api/tasks/investigate-the-flaky-login-test/resume")).andExpect(jsonPath("$.status").value("READY"));
        mvc.perform(post("/api/tasks/investigate-the-flaky-login-test/cancel")).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/api/tasks/investigate-the-flaky-login-test/resume")).andExpect(status().isConflict());
        mvc.perform(post("/api/tasks/nope/approve")).andExpect(status().isNotFound());
    }

    @Test
    void needsReviewFalseStartsReadyAndAnEvergreenTemplateCanBeFiled() throws Exception {
        postTask("""
                {"id": "nightly-review", "title": "Review one old module", "kind": "chat", "tier": "evergreen",
                 "prompt": "Pick one module and review it.", "every": "1d", "needsReview": false,
                 "spawn": {"tier": "backlog", "routeId": "code-default"}}
                """)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("nightly-review"))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.every").value("PT24H"))
                .andExpect(jsonPath("$.delivery").value("FILE"))
                .andExpect(jsonPath("$.spawn.needsReview").value(true));

        // A follow-up task that names its parent, as the dispatcher will file them.
        postTask("""
                {"title": "Fix what the review found", "kind": "chat", "prompt": "Fix it.", "parentTaskId": "nightly-review"}
                """)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentTaskId").value("nightly-review"))
                .andExpect(jsonPath("$.status").value("NEEDS_REVIEW"));

        // The same title again gets the next free id.
        postTask("""
                {"title": "Fix what the review found", "kind": "chat", "prompt": "Fix it."}
                """)
                .andExpect(jsonPath("$.id").value("fix-what-the-review-found-2"));
    }

    @Test
    void rejectsBadTasks() throws Exception {
        postTask("""
                {"id": "taken", "title": "First", "kind": "chat", "prompt": "Hi."}
                """).andExpect(status().isCreated());
        postTask("""
                {"id": "taken", "title": "Second", "kind": "chat", "prompt": "Hi."}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("already exists")));

        postTask("""
                {"id": "../../evil", "title": "Escape", "kind": "chat", "prompt": "Hi."}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("id must be")));
        assertThat(CONFIG_DIR.resolveSibling("evil.yaml")).doesNotExist();

        postTask("""
                {"title": "No such route", "kind": "chat", "prompt": "Hi.", "routeId": "nope"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("route 'nope' is not in routes.yaml")));
        assertThat(CONFIG_DIR.resolve("tasks/no-such-route.yaml")).doesNotExist();

        postTask("""
                {"title": "Code without a repo", "kind": "code", "prompt": "Hi."}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("workspace.repo is required")));
        postTask("""
                {"title": "Wrong kind", "kind": "poem", "prompt": "Hi."}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("kind must be one of code, chat, asset")));
        postTask("""
                {"kind": "chat", "prompt": "No title."}
                """).andExpect(status().isBadRequest());
        postTask("""
                {"title": "Orphan", "kind": "chat", "prompt": "Hi.", "parentTaskId": "no-such-parent"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("parent 'no-such-parent' is not a known task")));
    }

    @Test
    void changingTheRankRewritesTheYamlFile() throws Exception {
        mvc.perform(patch("/api/tasks/tests-billing-module").contentType(MediaType.APPLICATION_JSON).content("""
                {"rank": 3}
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rank").value(3))
                .andExpect(jsonPath("$.status").value("READY"));

        assertThat(Files.readString(CONFIG_DIR.resolve("tasks/tests-billing-module.yaml")))
                .contains("rank: 3                 # lower runs first within the tier")
                .contains("tier: backlog            # scheduled | backlog | evergreen");

        // coverage-analysis.yaml has no rank line, so one is added.
        mvc.perform(patch("/api/tasks/coverage-analysis").contentType(MediaType.APPLICATION_JSON).content("""
                {"rank": 12}
                """))
                .andExpect(jsonPath("$.rank").value(12));
        assertThat(Files.readString(CONFIG_DIR.resolve("tasks/coverage-analysis.yaml"))).endsWith("\nrank: 12\n");

        // An empty patch changes nothing.
        String before = Files.readString(CONFIG_DIR.resolve("tasks/tests-billing-module.yaml"));
        patchTask("tests-billing-module", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.rank").value(3));
        assertThat(Files.readString(CONFIG_DIR.resolve("tasks/tests-billing-module.yaml"))).isEqualTo(before);
        mvc.perform(patch("/api/tasks/nope").contentType(MediaType.APPLICATION_JSON).content("""
                {"rank": 1}
                """)).andExpect(status().isNotFound());
    }

    @Test
    void editingATaskRewritesItsFileAndSurvivesTheNextSync() throws Exception {
        postTask("""
                {"id": "edit-me", "title": "First title", "kind": "code", "rank": 40, "prompt": "Do the first thing.",
                 "workspace": {"repo": "~/code/my-app"}, "estimate": {"costPercent": 4}, "deadline": "2026-12-20T18:00:00Z",
                 "needsReview": false}
                """).andExpect(status().isCreated());

        patchTask("edit-me", """
                {"title": "Second title", "tier": "scheduled", "prompt": "Do the second thing.\\nCarefully.",
                 "workspace": {"baseBranch": "develop"}, "delivery": "pull_request", "estimate": {"maxMinutes": 50},
                 "routeId": "chat-default", "enabled": false}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Second title"))
                .andExpect(jsonPath("$.tier").value("SCHEDULED"))
                .andExpect(jsonPath("$.prompt").value("Do the second thing.\nCarefully."))
                .andExpect(jsonPath("$.workspace.repo").value("~/code/my-app"))
                .andExpect(jsonPath("$.workspace.baseBranch").value("develop"))
                .andExpect(jsonPath("$.delivery").value("PULL_REQUEST"))
                .andExpect(jsonPath("$.estimate.costPercent").value(4.0))
                .andExpect(jsonPath("$.estimate.maxMinutes").value(50))
                .andExpect(jsonPath("$.routeId").value("chat-default"))
                .andExpect(jsonPath("$.enabled").value(false))
                // Untouched fields and the runtime state stay.
                .andExpect(jsonPath("$.rank").value(40))
                .andExpect(jsonPath("$.deadline").value("2026-12-20T18:00:00Z"))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.source").value("API"));

        String file = Files.readString(CONFIG_DIR.resolve("tasks/edit-me.yaml"));
        assertThat(file).contains("title: Second title")
                .contains("prompt: |\n  Do the second thing.\n  Carefully.\n")
                .contains("base_branch: develop")
                .contains("enabled: false")
                .contains("source: api");

        // null takes a field back to its default; the file is what the next sync reads.
        patchTask("edit-me", """
                {"deadline": null, "routeId": null, "enabled": null, "estimate": {"maxMinutes": null}}
                """)
                .andExpect(jsonPath("$.deadline").doesNotExist())
                .andExpect(jsonPath("$.routeId").value("code-default"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.estimate.maxMinutes").value(30));
        backlog.sync();
        mvc.perform(get("/api/tasks/edit-me"))
                .andExpect(jsonPath("$.title").value("Second title"))
                .andExpect(jsonPath("$.deadline").doesNotExist())
                .andExpect(jsonPath("$.workspace.baseBranch").value("develop"));
    }

    @Test
    void editingAHandWrittenFileKeepsItsSourceAndARankChangeKeepsItsComments() throws Exception {
        Path file = CONFIG_DIR.resolve("tasks/hand-written.yml");
        Files.writeString(file, """
                # Written by hand.
                title: Tidy the docs
                kind: chat
                rank: 7   # early
                prompt: Tidy the docs folder.
                """);
        backlog.sync();

        patchTask("hand-written", """
                {"rank": 8}
                """).andExpect(jsonPath("$.rank").value(8));
        assertThat(Files.readString(file)).startsWith("# Written by hand.").contains("rank: 8   # early");

        patchTask("hand-written", """
                {"every": "7d", "tier": "evergreen", "spawn": {"tier": "backlog", "needsReview": true}}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.every").value("PT168H"))
                .andExpect(jsonPath("$.spawn.tier").value("BACKLOG"))
                .andExpect(jsonPath("$.source").value("YAML"))
                .andExpect(jsonPath("$.file").value("hand-written.yml"));
        assertThat(Files.readString(file)).doesNotContain("# Written by hand.")
                .contains("id: hand-written")
                .contains("every: 7d")
                .contains("needs_review: false")
                .contains("source: yaml");
    }

    @Test
    void anEditStartsFromWhatTheFileSaysNow() throws Exception {
        Path file = CONFIG_DIR.resolve("tasks/edited-by-hand.yaml");
        Files.writeString(file, """
                title: Old title
                kind: chat
                rank: 7
                prompt: Old prompt.
                needs_review: false
                """);
        backlog.sync();

        // The owner changes the file by hand, and no sync has run since.
        Files.writeString(file, """
                # Changed by hand.
                title: Title from the hand edit
                kind: chat
                rank: 7   # early
                prompt: Prompt from the hand edit.
                needs_review: false
                """);
        patchTask("edited-by-hand", """
                {"rank": 3}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rank").value(3))
                .andExpect(jsonPath("$.title").value("Title from the hand edit"));
        // A rank-only change still touches only the rank line, comments included.
        assertThat(Files.readString(file)).isEqualTo("""
                # Changed by hand.
                title: Title from the hand edit
                kind: chat
                rank: 3   # early
                prompt: Prompt from the hand edit.
                needs_review: false
                """);

        Files.writeString(file, Files.readString(file).replace("Prompt from the hand edit.", "Second hand edit."));
        patchTask("edited-by-hand", """
                {"enabled": false}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.prompt").value("Second hand edit."))
                .andExpect(jsonPath("$.title").value("Title from the hand edit"));
        assertThat(Files.readString(file)).contains("prompt: Second hand edit.").contains("enabled: false");
    }

    @Test
    void aFileWithAMistakeIsNotOverwritten() throws Exception {
        postTask("""
                {"id": "broken-file", "title": "Broken", "kind": "chat", "prompt": "Hi.", "needsReview": false}
                """).andExpect(status().isCreated());
        Path file = CONFIG_DIR.resolve("tasks/broken-file.yaml");
        String broken = Files.readString(file).replace("kind: chat", "kind: poem");
        Files.writeString(file, broken);

        patchTask("broken-file", """
                {"title": "Fixed through the API"}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("Fix the file first")));
        patchTask("broken-file", """
                {"rank": 1}
                """).andExpect(status().isConflict());
        assertThat(Files.readString(file)).isEqualTo(broken);
        // No temporary file is left behind either.
        try (var files = Files.list(CONFIG_DIR.resolve("tasks"))) {
            assertThat(files.map(f -> f.getFileName().toString())).noneMatch(name -> name.endsWith(".tmp"));
        }
    }

    @Test
    void aPartialSpawnKeepsTheOtherSpawnSettings() throws Exception {
        postTask("""
                {"id": "spawning-template", "title": "Find work", "kind": "chat", "tier": "evergreen", "every": "7d",
                 "prompt": "Look for work.", "needsReview": false,
                 "spawn": {"tier": "scheduled", "routeId": "chat-default", "needsReview": true}}
                """).andExpect(status().isCreated());

        patchTask("spawning-template", """
                {"spawn": {"needsReview": false}}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spawn.tier").value("SCHEDULED"))
                .andExpect(jsonPath("$.spawn.routeId").value("chat-default"))
                .andExpect(jsonPath("$.spawn.needsReview").value(false));
    }

    /**
     * A run cannot start between the "not running" check of an edit and its write: the start
     * waits until the edit is in, and then sees the new definition.
     */
    @Test
    void aRunThatStartsDuringAnEditWaitsForIt() throws Exception {
        postTask("""
                {"id": "edit-then-run", "title": "Before", "kind": "chat", "prompt": "Hi.", "needsReview": false}
                """).andExpect(status().isCreated());

        AtomicReference<Task> started = new AtomicReference<>();
        Thread runStart = new Thread(() -> started.set(backlog.markRunning("edit-then-run")));
        backlog.update("edit-then-run", current -> {
            runStart.start();
            try {
                runStart.join(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            assertThat(runStart.isAlive()).as("the run start waits for the edit").isTrue();
            return new NewTask(null, "After", current.tier(), current.rank(), current.kind(), current.prompt(), null,
                    null, null, null, null, null, null, null, false, null, null, null);
        });
        runStart.join(10_000);

        assertThat(started.get().status()).isEqualTo(TaskStatus.RUNNING);
        assertThat(started.get().title()).isEqualTo("After");
        backlog.markInterrupted("edit-then-run");
    }

    @Test
    void rejectsEditsThatAreNotAllowed() throws Exception {
        postTask("""
                {"id": "locked", "title": "Locked", "kind": "chat", "prompt": "Hi.", "needsReview": false}
                """).andExpect(status().isCreated());
        String before = Files.readString(CONFIG_DIR.resolve("tasks/locked.yaml"));

        patchTask("locked", """
                {"id": "other"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("id cannot be changed")));
        patchTask("locked", """
                {"parentTaskId": "coverage-analysis"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("parentTaskId cannot be changed")));
        patchTask("locked", """
                {"titel": "Typo"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("titel")));
        patchTask("locked", """
                {"source": "yaml"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("source")));
        patchTask("locked", """
                {"kind": "poem"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("kind must be one of code, chat, asset")));
        patchTask("locked", """
                {"kind": "code"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("workspace.repo is required")));
        patchTask("locked", """
                {"routeId": "nope"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("route 'nope' is not in routes.yaml")));
        patchTask("locked", """
                {"every": "7d"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("every is only for tier evergreen")));
        patchTask("locked", "[1, 2]").andExpect(status().isBadRequest());
        assertThat(Files.readString(CONFIG_DIR.resolve("tasks/locked.yaml"))).isEqualTo(before);

        backlog.markRunning("locked");
        patchTask("locked", """
                {"title": "Changed while running"}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("while it runs")));
        backlog.markInterrupted("locked");

        Files.delete(CONFIG_DIR.resolve("tasks/locked.yaml"));
        backlog.sync();
        patchTask("locked", """
                {"title": "Changed after removal"}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("has no file")));
        patchTask("nope", "{}").andExpect(status().isNotFound());
    }

    /** Requests that fail validation get a problem detail whose {@code detail} names the field. */
    @Test
    void validationErrorsSayWhichFieldIsWrong() throws Exception {
        postTask("""
                {"title": "  ", "kind": "chat", "prompt": "Hi."}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.detail").value("title must not be blank"));
        postTask("""
                {"kind": "code", "workspace": {"repo": ""}}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail")
                        .value("prompt must not be blank; title must not be blank; workspace.repo must not be blank"));
        patchTask("tests-billing-module", """
                {"title": " ", "workspace": {"repo": ""}}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("title must not be blank; workspace.repo must not be blank"));
        postTask("this is not JSON")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("The request body could not be read as JSON")));

        mvc.perform(get("/api/dispatch/decisions").param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("limit must be at least 1"));
        mvc.perform(get("/api/dispatch/decisions").param("limit", "5001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("limit must be at most 5000"));
        mvc.perform(get("/api/dispatch/decisions").param("limit", "many"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("limit must be a whole number, got 'many'"));
        mvc.perform(get("/api/dispatch/decisions").param("since", "yesterday"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("since must be a time")));
        mvc.perform(get("/api/usage/windows/test-plan.five_hour/samples").param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("limit must be at least 1"));
    }

    @Test
    void listsRoutesAndExecutors() throws Exception {
        mvc.perform(get("/api/routes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[1].id").value("code-default"))
                .andExpect(jsonPath("$[1].name").value("Code tasks"))
                .andExpect(jsonPath("$[1].executors[0].id").value("claude-code-local"))
                .andExpect(jsonPath("$[1].executors[1].id").value("codex-local"));

        mvc.perform(get("/api/executors"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].planId").value("test-plan"))
                .andExpect(jsonPath("$[0].type").value("CLAUDE_CODE"))
                .andExpect(jsonPath("$[0].skills[1]").value("chat"))
                .andExpect(jsonPath("$[1].model").value("gpt-test"));
    }

    private ResultActions patchTask(String id, String json) throws Exception {
        return mvc.perform(patch("/api/tasks/" + id).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions postTask(String json) throws Exception {
        return mvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
