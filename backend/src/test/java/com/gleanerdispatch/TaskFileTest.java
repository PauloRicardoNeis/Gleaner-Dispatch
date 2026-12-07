package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.backlog.BacklogProperties;
import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.backlog.Intervals;
import com.gleanerdispatch.backlog.InvalidConfigException;
import com.gleanerdispatch.backlog.NewTask;
import com.gleanerdispatch.backlog.RoutesFileReader;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskDefinition;
import com.gleanerdispatch.backlog.TaskFileReader;
import com.gleanerdispatch.backlog.TaskFileWriter;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskSource;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;

/** Reading and writing YAML, without Spring or a database. */
class TaskFileTest {

    private static final Path TEST_TASKS = Path.of("src/test/resources/test-config/tasks");

    private final TaskFileReader reader = new TaskFileReader(new BacklogProperties(
            Duration.ofHours(48), 100, 5, 30, Map.of("code", "code-default", "chat", "chat-default")));

    @Test
    void readsTheOneOffTaskFromTheSpec() throws IOException {
        TaskDefinition task = reader.parse("tests-billing-module.yaml",
                Files.readString(TEST_TASKS.resolve("tests-billing-module.yaml")));

        assertThat(task.id()).isEqualTo("tests-billing-module");
        assertThat(task.title()).isEqualTo("Write unit tests for the billing module");
        assertThat(task.tier()).isEqualTo(Tier.BACKLOG);
        assertThat(task.rank()).isEqualTo(20);
        assertThat(task.kind()).isEqualTo(TaskKind.CODE);
        assertThat(task.prompt()).startsWith("Add JUnit tests for src/main/java/app/billing. Aim for the untested\nbranches")
                .endsWith("Do not change production code.");
        assertThat(task.workspace()).isEqualTo(new Task.Workspace("~/code/my-app", "main"));
        assertThat(task.delivery()).isEqualTo(Delivery.PULL_REQUEST);
        assertThat(task.estimate()).isEqualTo(new Task.Estimate(6, 45));
        assertThat(task.routeId()).isEqualTo("code-default");
        assertThat(task.needsReview()).isFalse();
        assertThat(task.enabled()).isTrue();
        assertThat(task.source()).isEqualTo(TaskSource.YAML);
        assertThat(task.initialStatus()).isEqualTo(TaskStatus.READY);
    }

    @Test
    void readsTheEvergreenTemplateFromTheSpecAndFillsDefaults() throws IOException {
        TaskDefinition task = reader.parse("coverage-analysis.yaml",
                Files.readString(TEST_TASKS.resolve("coverage-analysis.yaml")));

        assertThat(task.tier()).isEqualTo(Tier.EVERGREEN);
        assertThat(task.kind()).isEqualTo(TaskKind.CHAT);
        assertThat(task.every()).isEqualTo(Duration.ofDays(7));
        assertThat(task.spawn()).isEqualTo(new Task.Spawn(Tier.BACKLOG, "code-default", true));
        // Left out of the file, so the defaults apply:
        assertThat(task.rank()).isEqualTo(100);
        assertThat(task.workspace()).isNull();
        assertThat(task.delivery()).isEqualTo(Delivery.FILE);
        assertThat(task.estimate()).isEqualTo(new Task.Estimate(5, 30));
        assertThat(task.routeId()).isEqualTo("chat-default");
    }

    @Test
    void idDefaultsToTheFileNameAndDeadlineAcceptsDateOrTime() {
        String yaml = """
                title: Release notes
                tier: scheduled
                kind: chat
                prompt: Write them.
                deadline: %s
                needs_review: true
                enabled: false
                """;
        TaskDefinition bareDate = reader.parse("release-notes.yaml", yaml.formatted("2026-12-15"));
        assertThat(bareDate.id()).isEqualTo("release-notes");
        assertThat(bareDate.deadline()).isEqualTo(Instant.parse("2026-12-15T00:00:00Z"));
        assertThat(bareDate.initialStatus()).isEqualTo(TaskStatus.NEEDS_REVIEW);
        assertThat(bareDate.enabled()).isFalse();

        assertThat(reader.parse("a.yml", yaml.formatted("2026-12-15T18:00:00-03:00")).deadline())
                .isEqualTo(Instant.parse("2026-12-15T21:00:00Z"));
        assertThat(reader.parse("a.yaml", yaml.formatted("'2026-12-15T18:00:00Z'")).deadline())
                .isEqualTo(Instant.parse("2026-12-15T18:00:00Z"));
    }

    @Test
    void explainsWhatIsWrong() {
        assertInvalid("title: [unclosed", "not valid YAML");
        assertInvalid("", "the file is empty");
        assertInvalid("title: T\nprompt: P\n", "kind is required");
        assertInvalid("kind: chat\nprompt: P\n", "title is required");
        assertInvalid("title: T\nkind: chat\nprompt: P\ntier: urgent\n", "tier must be one of scheduled, backlog, evergreen");
        assertInvalid("title: T\nkind: code\nprompt: P\n", "workspace.repo is required for a code task");
        assertInvalid("title: T\nkind: chat\nprompt: P\ndelivery: pull_request\n", "delivery of a chat task must be file");
        assertInvalid("title: T\nkind: chat\nprompt: P\nevery: 7d\n", "every is only for tier evergreen");
        assertInvalid("title: T\nkind: chat\nprompt: P\ntier: evergreen\nevery: weekly\n", "every must be a number and a unit");
        assertInvalid("title: T\nkind: chat\nprompt: P\nestimate:\n  cost_precent: 3\n", "unknown key(s): estimate.cost_precent");
        assertInvalid("title: T\nkind: chat\nprompt: P\nestimate:\n  cost_percent: 0\n", "estimate.cost_percent must be above 0");
        assertInvalid("title: T\nkind: chat\nprompt: P\nrank: first\n", "rank must be a whole number");
        assertInvalid("title: T\nkind: asset\nprompt: P\n", "there is no default route for kind asset");
        assertInvalid("id: ../evil\ntitle: T\nkind: chat\nprompt: P\n", "id must be");
    }

    private void assertInvalid(String yaml, String expectedMessagePart) {
        assertThatThrownBy(() -> reader.parse("some-task.yaml", yaml))
                .isInstanceOf(InvalidConfigException.class)
                .hasMessageContaining(expectedMessagePart);
    }

    @Test
    void aTaskWrittenForTheApiReadsBackTheSame() {
        NewTask newTask = new NewTask(null, "Fix: the \"flaky\" test #12", Tier.EVERGREEN, 7, TaskKind.CODE,
                "Line one: with a colon\nLine two\n", new Task.Workspace("~/code/my-app", "develop"),
                Delivery.BRANCH, 2.5, 20, "code-default", Instant.parse("2026-12-24T12:00:00Z"), Duration.ofHours(12),
                new Task.Spawn(Tier.BACKLOG, "code-default", true), null, null, "coverage-analysis", null);

        String yaml = TaskFileWriter.toYaml("fix-flaky", newTask);
        assertThat(yaml).contains("prompt: |\n  Line one: with a colon\n  Line two\n").contains("every: 12h");

        TaskDefinition task = reader.parse("fix-flaky.yaml", yaml);
        assertThat(task).isEqualTo(new TaskDefinition("fix-flaky", "Fix: the \"flaky\" test #12", Tier.EVERGREEN, 7,
                TaskKind.CODE, "Line one: with a colon\nLine two", new Task.Workspace("~/code/my-app", "develop"),
                Delivery.BRANCH, new Task.Estimate(2.5, 20), "code-default", "coverage-analysis",
                true, true, Instant.parse("2026-12-24T12:00:00Z"), Duration.ofHours(12),
                new Task.Spawn(Tier.BACKLOG, "code-default", true), TaskSource.API, "fix-flaky.yaml"));
    }

    @Test
    void changingTheRankKeepsTheRestOfTheFile() {
        assertThat(TaskFileWriter.withRank("id: a\nrank: 20                 # lower runs first\nkind: chat\n", 3))
                .isEqualTo("id: a\nrank: 3                 # lower runs first\nkind: chat\n");
        assertThat(TaskFileWriter.withRank("rank: 20\r\nkind: chat\r\n", 3)).isEqualTo("rank: 3\r\nkind: chat\r\n");
        // A "rank:" inside the prompt is indented, so it is left alone and the key is added at the end.
        assertThat(TaskFileWriter.withRank("id: a\nprompt: |\n  rank: 1 is best", 3))
                .isEqualTo("id: a\nprompt: |\n  rank: 1 is best\nrank: 3\n");
    }

    @Test
    void intervalsReadAndWriteTheShortNotation() {
        assertThat(Intervals.parse("90m")).isEqualTo(Duration.ofMinutes(90));
        assertThat(Intervals.parse("2w")).isEqualTo(Duration.ofDays(14));
        assertThat(Intervals.format(Duration.ofDays(7))).isEqualTo("7d");
        assertThat(Intervals.format(Duration.ofMinutes(90))).isEqualTo("90m");
    }

    @Test
    void readsRoutesFile() throws IOException {
        RoutesFileReader.RoutesFile file = new RoutesFileReader()
                .parse(Files.readString(Path.of("src/test/resources/test-config/routes.yaml")));

        assertThat(file.executors()).hasSize(2);
        assertThat(file.executors().get(1).type()).isEqualTo(ExecutorType.CODEX);
        assertThat(file.executors().get(1).skills()).containsExactly("code");
        assertThat(file.executors().get(1).model()).isEqualTo("gpt-test");
        assertThat(file.executors().get(0).location()).isEqualTo("local");
        assertThat(file.routes().get(0).executorIds()).isEqualTo(List.of("claude-code-local", "codex-local"));
        assertThat(file.routes().get(1).name()).isEqualTo("chat-default");

        assertThatThrownBy(() -> new RoutesFileReader().parse("executors:\n  - id: x\n    plan: p\n    type: gemini\n"))
                .isInstanceOf(InvalidConfigException.class)
                .hasMessageContaining("executors[0].type must be one of claude_code, codex, codex_cloud, api");
    }

    @Test
    void theShippedExamplesAreValidAndSwitchedOff() throws IOException {
        for (String name : List.of("tests-billing-module.yaml", "coverage-analysis.yaml", "release-notes.yaml")) {
            TaskDefinition task = reader.parse(name, Files.readString(Path.of("../config/tasks/examples", name)));
            assertThat(task.enabled()).as(name).isFalse();
        }
        assertThat(new RoutesFileReader().parse(Files.readString(Path.of("../config/routes.yaml"))).routes())
                .extracting(RoutesFileReader.RouteEntry::id).containsExactly("code-default", "chat-default", "asset-default");
    }
}
