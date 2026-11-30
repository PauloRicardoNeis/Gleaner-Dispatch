package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskConflictException;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;
import com.gleanerdispatch.backlog.UnknownRouteException;
import com.gleanerdispatch.store.EventRepository;

/**
 * YAML files to database and back out as dispatch candidates. All tests share one copy of the
 * test config folder and one database, so each test uses its own file names.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class BacklogSyncTest {

    private static final Path CONFIG_DIR = TestConfigDir.fresh();
    private static final Path TASKS_DIR = CONFIG_DIR.resolve("tasks");

    @DynamicPropertySource
    static void useOwnConfigDir(DynamicPropertyRegistry registry) {
        registry.add("gleaner.config-dir", CONFIG_DIR::toString);
    }

    @Autowired
    BacklogService backlog;

    @Autowired
    EventRepository events;

    @Test
    void startupLoadsTasksRoutesAndExecutors() {
        assertThat(backlog.find("tests-billing-module")).hasValueSatisfying(task -> {
            assertThat(task.status()).isEqualTo(TaskStatus.READY);
            assertThat(task.estimate()).isEqualTo(new Task.Estimate(6, 45));
            assertThat(task.file()).isEqualTo("tests-billing-module.yaml");
            assertThat(task.createdAt()).isNotNull();
        });
        assertThat(backlog.get("coverage-analysis").every()).isEqualTo(Duration.ofDays(7));
        assertThat(backlog.get("coverage-analysis").spawn()).isEqualTo(new Task.Spawn(Tier.BACKLOG, "code-default", true));

        assertThat(backlog.route("code-default").executors()).extracting(Executor::id)
                .containsExactly("claude-code-local", "codex-local");
        assertThat(backlog.route("chat-default").executors()).extracting(Executor::id).containsExactly("claude-code-local");
        assertThat(backlog.executors()).extracting(Executor::planId).containsExactly("test-plan", "test-plan");
        assertThatThrownBy(() -> backlog.route("nope")).isInstanceOf(UnknownRouteException.class);
    }

    @Test
    void editingAFileUpdatesTheDefinitionButKeepsTheStatus() throws IOException {
        writeTask("edit-me", "title: Before\nrank: 50\nkind: chat\nprompt: Say hi.\n");
        backlog.sync();
        backlog.pause("edit-me");
        Instant created = backlog.get("edit-me").createdAt();

        writeTask("edit-me", "title: After\nrank: 7\nkind: chat\nprompt: Say hello.\n");
        BacklogService.SyncReport report = backlog.sync();

        Task task = backlog.get("edit-me");
        assertThat(report.tasksUpdated()).isEqualTo(1);
        assertThat(task.title()).isEqualTo("After");
        assertThat(task.rank()).isEqualTo(7);
        assertThat(task.prompt()).isEqualTo("Say hello.");
        assertThat(task.status()).isEqualTo(TaskStatus.PAUSED);
        assertThat(task.createdAt()).isEqualTo(created);

        // Nothing changed, so nothing is written.
        assertThat(backlog.sync().tasksUpdated()).isZero();
        assertThat(backlog.get("edit-me").updatedAt()).isEqualTo(task.updatedAt());
    }

    @Test
    void aDeletedFileMarksTheTaskRemovedAndAReturningFileStartsItOver() throws IOException {
        writeTask("come-and-go", "title: Come and go\nkind: chat\nprompt: Hi.\n");
        backlog.sync();
        backlog.pause("come-and-go");

        Files.delete(TASKS_DIR.resolve("come-and-go.yaml"));
        assertThat(backlog.sync().tasksRemoved()).isEqualTo(1);

        assertThat(backlog.get("come-and-go").status()).isEqualTo(TaskStatus.REMOVED);
        assertThat(backlog.tasks(null, null)).extracting(Task::id).doesNotContain("come-and-go");
        assertThat(backlog.tasks(TaskStatus.REMOVED, null)).extracting(Task::id).contains("come-and-go");
        assertThat(backlog.sync().tasksRemoved()).isZero();

        writeTask("come-and-go", "title: Back again\nkind: chat\nprompt: Hi.\n");
        backlog.sync();
        assertThat(backlog.get("come-and-go").status()).isEqualTo(TaskStatus.READY);
        assertThat(backlog.get("come-and-go").title()).isEqualTo("Back again");
    }

    @Test
    void aBrokenFileIsReportedOncePerChangeAndBreaksNothingElse() throws IOException {
        writeTask("neighbour", "title: Neighbour\nkind: chat\nprompt: Hi.\n");
        writeTask("breaks", "title: Good version\nkind: chat\nprompt: Hi.\n");
        backlog.sync();

        writeTask("breaks", "title: [unclosed\nkind: chat\n");
        writeTask("neighbour", "title: Neighbour, edited\nkind: chat\nprompt: Hi.\n");
        BacklogService.SyncReport report = backlog.sync();

        assertThat(report.errors()).isEqualTo(1);
        assertThat(backlog.get("neighbour").title()).isEqualTo("Neighbour, edited");
        // The broken task keeps its last good definition and is not treated as deleted.
        assertThat(backlog.get("breaks").title()).isEqualTo("Good version");
        assertThat(backlog.get("breaks").status()).isEqualTo(TaskStatus.READY);
        assertThat(configErrors("tasks/breaks.yaml")).hasSize(1);
        assertThat(configErrors("tasks/breaks.yaml").get(0)).contains("not valid YAML");

        backlog.sync();
        backlog.sync();
        assertThat(configErrors("tasks/breaks.yaml")).hasSize(1);

        // A different mistake in the same file is a new event.
        writeTask("breaks", "title: Other mistake\nkind: chat\nprompt: Hi.\nroute: no-such-route\n");
        backlog.sync();
        backlog.sync();
        assertThat(configErrors("tasks/breaks.yaml")).hasSize(2);
        assertThat(configErrors("tasks/breaks.yaml").get(0)).contains("route 'no-such-route' is not in routes.yaml");
        assertThat(backlog.get("breaks").title()).isEqualTo("Good version");

        writeTask("breaks", "title: Fixed\nkind: chat\nprompt: Hi.\n");
        assertThat(backlog.sync().errors()).isZero();
        assertThat(backlog.get("breaks").title()).isEqualTo("Fixed");
        assertThat(configErrors("tasks/breaks.yaml")).hasSize(2);
    }

    @Test
    void twoFilesWithTheSameIdAreAnError() throws IOException {
        writeTask("twin-a", "id: twin\ntitle: First\nkind: chat\nprompt: Hi.\n");
        writeTask("twin-b", "id: twin\ntitle: Second\nkind: chat\nprompt: Hi.\n");
        backlog.sync();

        assertThat(backlog.get("twin").title()).isEqualTo("First");
        assertThat(configErrors("tasks/twin-b.yaml").get(0)).contains("id 'twin' is already used by twin-a.yaml");

        Files.delete(TASKS_DIR.resolve("twin-b.yaml"));
        assertThat(backlog.sync().errors()).isZero();
    }

    @Test
    void routesFileIsCheckedAgainstPlansAndExecutors() throws IOException {
        Path routesFile = CONFIG_DIR.resolve("routes.yaml");
        String original = Files.readString(routesFile);
        Files.writeString(routesFile, original.replace("routes:", """
                  - id: ghost
                    plan: no-such-plan
                    type: api

                routes:
                  - id: ghost-route
                    executors: [ghost]
                  - id: extra
                    executors: [codex-local, claude-code-local]
                """));
        backlog.sync();

        assertThat(backlog.executors()).extracting(Executor::id).containsExactly("claude-code-local", "codex-local");
        assertThat(backlog.route("extra").executors()).extracting(Executor::id)
                .containsExactly("codex-local", "claude-code-local");
        assertThatThrownBy(() -> backlog.route("ghost-route")).isInstanceOf(UnknownRouteException.class);
        assertThat(configErrors("routes.yaml")).hasSize(1);
        assertThat(configErrors("routes.yaml").get(0))
                .contains("executor 'ghost' uses plan 'no-such-plan', which is not in plans.yaml")
                .contains("route 'ghost-route' lists unknown executor(s) [ghost]");

        // A task on a route that later leaves routes.yaml stays in the database but is not a candidate.
        writeTask("on-extra", "title: On the extra route\nkind: chat\nprompt: Hi.\nroute: extra\n");
        backlog.sync();
        assertThat(candidateIds("on-extra")).containsExactly("on-extra");

        Files.writeString(routesFile, original);
        backlog.sync();
        assertThatThrownBy(() -> backlog.route("extra")).isInstanceOf(UnknownRouteException.class);
        assertThat(backlog.routes()).extracting(r -> r.id()).containsExactly("chat-default", "code-default");
        assertThat(candidateIds("on-extra")).isEmpty();
        assertThat(configErrors("tasks/on-extra.yaml")).hasSize(1);

        Files.delete(TASKS_DIR.resolve("on-extra.yaml"));
        backlog.sync();
    }

    @Test
    void candidatesComeInDispatchOrderAndOnlyWhenRunnable() throws IOException {
        Instant now = Instant.now();
        writeTask("c-evergreen", "title: E\ntier: evergreen\nrank: 1\nkind: chat\nprompt: P\nevery: 7d\n");
        writeTask("c-backlog-9", "title: B9\ntier: backlog\nrank: 9\nkind: chat\nprompt: P\n");
        writeTask("c-backlog-2", "title: B2\ntier: backlog\nrank: 2\nkind: chat\nprompt: P\n");
        writeTask("c-scheduled", "title: S\ntier: scheduled\nrank: 5\nkind: chat\nprompt: P\n");
        writeTask("c-due-soon", "title: D\ntier: scheduled\nrank: 80\nkind: chat\nprompt: P\ndeadline: '%s'\n"
                .formatted(now.plus(Duration.ofHours(6))));
        writeTask("c-review", "title: R\ntier: scheduled\nrank: 1\nkind: chat\nprompt: P\nneeds_review: true\n");
        writeTask("c-disabled", "title: X\ntier: scheduled\nrank: 1\nkind: chat\nprompt: P\nenabled: false\n");
        backlog.sync();

        assertThat(candidateIds("c-")).containsExactly("c-due-soon", "c-scheduled", "c-backlog-2", "c-backlog-9", "c-evergreen");

        // Approval lets a reviewed task in; pausing takes one out.
        assertThat(backlog.get("c-review").status()).isEqualTo(TaskStatus.NEEDS_REVIEW);
        backlog.approve("c-review");
        backlog.pause("c-backlog-2");
        assertThat(candidateIds("c-")).containsExactly("c-due-soon", "c-review", "c-scheduled", "c-backlog-9", "c-evergreen");

        // A finite task: ready, running, done.
        assertThat(backlog.markRunning("c-scheduled").status()).isEqualTo(TaskStatus.RUNNING);
        assertThat(candidateIds("c-")).doesNotContain("c-scheduled");
        assertThatThrownBy(() -> backlog.markRunning("c-scheduled")).isInstanceOf(TaskConflictException.class);
        assertThat(backlog.markDone("c-scheduled").status()).isEqualTo(TaskStatus.DONE);

        // A failed task waits for the owner.
        backlog.markRunning("c-backlog-9");
        assertThat(backlog.markFailed("c-backlog-9").status()).isEqualTo(TaskStatus.FAILED);
        assertThat(backlog.resume("c-backlog-9").status()).isEqualTo(TaskStatus.READY);

        // An evergreen template never becomes done; it waits "every" and is a candidate again.
        backlog.markRunning("c-evergreen");
        Task afterRun = backlog.markDone("c-evergreen");
        assertThat(afterRun.status()).isEqualTo(TaskStatus.READY);
        assertThat(afterRun.lastRunAt()).isNotNull();
        assertThat(candidateIds("c-")).doesNotContain("c-evergreen");
        assertThat(backlog.candidates(Instant.now().plus(Duration.ofDays(8)))).extracting(Task::id).contains("c-evergreen");

        backlog.recordEvergreenRun("c-evergreen", Instant.now().plus(Duration.ofDays(8)));
        assertThat(backlog.candidates(Instant.now().plus(Duration.ofDays(9)))).extracting(Task::id).doesNotContain("c-evergreen");

        // Reloading the files changes none of this.
        backlog.sync();
        assertThat(backlog.get("c-scheduled").status()).isEqualTo(TaskStatus.DONE);
        assertThat(backlog.get("c-evergreen").lastRunAt()).isNotNull();
    }

    private List<String> candidateIds(String idPrefix) {
        return backlog.candidates(Instant.now()).stream().map(Task::id).filter(id -> id.startsWith(idPrefix)).toList();
    }

    /** Messages of config_error events about one file, newest first. */
    private List<String> configErrors(String file) {
        return events.recent(1000).stream()
                .filter(e -> e.type().equals("config_error") && e.message().startsWith(file + ":"))
                .map(EventRepository.Event::message)
                .toList();
    }

    private static void writeTask(String fileNameWithoutExtension, String yaml) throws IOException {
        Files.writeString(TASKS_DIR.resolve(fileNameWithoutExtension + ".yaml"), yaml);
    }
}
