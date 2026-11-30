package com.gleanerdispatch.backlog;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.backlog.SpawnedTasks.Entry;
import com.gleanerdispatch.backlog.SpawnedTasks.Parsed;

/** Reading follow-up tasks out of an agent's answer: plain YAML, fenced blocks in markdown, and bad input. */
class SpawnedTasksTest {

    private static final Instant CREATED = Instant.parse("2026-11-01T00:00:00Z");

    private static Task template(Task.Workspace workspace, Task.Spawn spawn) {
        return new Task("coverage-analysis", "Analyse test coverage", Tier.EVERGREEN, 100, TaskKind.CHAT, "prompt", workspace,
                Delivery.FILE, new Task.Estimate(5, 30), "chat-default", null, false, true, null, Duration.ofDays(7), spawn,
                TaskSource.YAML, "coverage-analysis.yaml", TaskStatus.READY, null, CREATED, CREATED);
    }

    private static final Task TEMPLATE = template(null, new Task.Spawn(Tier.BACKLOG, "code-default", true));

    @Test
    void aYamlListGivesOneTaskPerItemWithTheTemplatesSettings() {
        Parsed parsed = SpawnedTasks.parse("""
                - title: Write tests for the billing module
                  kind: code
                  prompt: |
                    Add tests for src/billing.
                    Do not change production code.
                  workspace:
                    repo: ~/code/my-app
                    base_branch: develop
                  delivery: pull_request
                  estimate:
                    cost_percent: 4
                    max_minutes: 40
                - title: Explain the flaky login test
                  kind: chat
                  prompt: Find out why LoginTest fails one run in ten.
                """, TEMPLATE);

        assertThat(parsed.problem()).isNull();
        assertThat(parsed.entries()).extracting(Entry::error).containsOnlyNulls();
        assertThat(parsed.entries()).extracting(Entry::label)
                .containsExactly("'Write tests for the billing module'", "'Explain the flaky login test'");
        NewTask first = parsed.entries().get(0).task();
        assertThat(first.title()).isEqualTo("Write tests for the billing module");
        assertThat(first.kind()).isEqualTo(TaskKind.CODE);
        assertThat(first.prompt()).isEqualTo("Add tests for src/billing.\nDo not change production code.");
        assertThat(first.workspace()).isEqualTo(new Task.Workspace("~/code/my-app", "develop"));
        assertThat(first.delivery()).isEqualTo(Delivery.PULL_REQUEST);
        assertThat(first.costPercent()).isEqualTo(4.0);
        assertThat(first.maxMinutes()).isEqualTo(40);
        // These always come from the template.
        assertThat(first.tier()).isEqualTo(Tier.BACKLOG);
        assertThat(first.routeId()).isEqualTo("code-default");
        assertThat(first.needsReview()).isTrue();
        assertThat(first.parentTaskId()).isEqualTo("coverage-analysis");
        assertThat(first.source()).isEqualTo(TaskSource.API);
        // A follow-up task never files tasks itself and is never evergreen.
        assertThat(first.spawn()).isNull();
        assertThat(first.every()).isNull();

        NewTask second = parsed.entries().get(1).task();
        assertThat(second.kind()).isEqualTo(TaskKind.CHAT);
        assertThat(second.workspace()).isNull();
        assertThat(second.delivery()).isNull();
        assertThat(second.costPercent()).isNull();
    }

    @Test
    void severalDocumentsASingleTaskAndATasksBlockAreAcceptedToo() {
        Parsed documents = SpawnedTasks.parse("""
                title: First
                kind: chat
                prompt: One.
                ---
                title: Second
                kind: chat
                prompt: Two.
                """, TEMPLATE);
        assertThat(documents.entries()).extracting(entry -> entry.task().title()).containsExactly("First", "Second");

        Parsed block = SpawnedTasks.parse("""
                tasks:
                  - title: Third
                    kind: chat
                    prompt: Three.
                """, TEMPLATE);
        assertThat(block.entries()).extracting(entry -> entry.task().title()).containsExactly("Third");
    }

    @Test
    void fencedBlocksInAMarkdownAnswerAreRead() {
        Parsed parsed = SpawnedTasks.parse("""
                # Coverage report

                The three riskiest areas are billing, login and export. I ran:

                ```
                ./gradlew jacocoTestReport && echo "done: 41%"
                ```

                ```json
                {"title": "not a task", "kind": "chat", "prompt": "JSON blocks are not read"}
                ```

                Here are the tasks:

                ```yaml
                - title: Write tests for billing
                  kind: code
                  prompt: Add tests for src/billing.
                ```

                And one more, as its own block:

                  ```yml
                  title: Write tests for login
                  kind: code
                  prompt: Add tests for src/login.
                  ```

                That is all.
                """, template(new Task.Workspace("~/code/my-app", "main"), new Task.Spawn(Tier.SCHEDULED, null, false)));

        assertThat(parsed.problem()).isNull();
        assertThat(parsed.entries()).extracting(Entry::error).containsOnlyNulls();
        assertThat(parsed.entries()).extracting(entry -> entry.task().title())
                .containsExactly("Write tests for billing", "Write tests for login");
        NewTask task = parsed.entries().get(0).task();
        // A code task that names no repository works in the template's.
        assertThat(task.workspace()).isEqualTo(new Task.Workspace("~/code/my-app", "main"));
        assertThat(task.tier()).isEqualTo(Tier.SCHEDULED);
        assertThat(task.routeId()).isNull();
        assertThat(task.needsReview()).isFalse();
    }

    @Test
    void invalidEntriesComeBackWithAnErrorAndDoNotStopTheOthers() {
        Parsed parsed = SpawnedTasks.parse("""
                - title: Fine
                  kind: chat
                  prompt: Do it.
                - kind: chat
                  prompt: No title.
                - title: Wrong kind
                  kind: poem
                  prompt: Hi.
                - title: Typo
                  kind: chat
                  prompt: Hi.
                  estimtae: { cost_percent: 3 }
                - title: Wants to spawn
                  kind: chat
                  prompt: Hi.
                  output:
                    spawn_tasks: { tier: backlog }
                - title: Wants to be evergreen
                  kind: chat
                  prompt: Hi.
                  every: 1h
                - just a sentence
                - title: Tries to pick its own tier
                  kind: chat
                  prompt: Hi.
                  tier: scheduled
                  route: somewhere-else
                  needs_review: false
                  parent: someone-else
                """, TEMPLATE);

        assertThat(parsed.problem()).isNull();
        List<Entry> entries = parsed.entries();
        assertThat(entries).hasSize(8);
        assertThat(entries.get(0).task()).isNotNull();
        assertThat(entries.get(1).error()).isEqualTo("title is required");
        assertThat(entries.get(1).label()).isEqualTo("task 2");
        assertThat(entries.get(2).error()).contains("kind must be one of code, chat, asset");
        assertThat(entries.get(2).label()).isEqualTo("'Wrong kind'");
        assertThat(entries.get(3).error()).isEqualTo("unknown key(s): estimtae");
        assertThat(entries.get(4).error()).contains("output is not allowed");
        assertThat(entries.get(5).error()).contains("every is not allowed");
        assertThat(entries.get(6).error()).isEqualTo("it must be a block of 'key: value' lines");
        assertThat(entries.subList(1, 7)).extracting(Entry::task).containsOnlyNulls();
        // What the template decides cannot be overridden from the answer; it is not an error to try.
        NewTask last = entries.get(7).task();
        assertThat(last.tier()).isEqualTo(Tier.BACKLOG);
        assertThat(last.routeId()).isEqualTo("code-default");
        assertThat(last.needsReview()).isTrue();
        assertThat(last.parentTaskId()).isEqualTo("coverage-analysis");
    }

    @Test
    void anAnswerWithoutYamlIsAProblemAndAnEmptyListIsNot() {
        assertThat(SpawnedTasks.parse("I looked at the coverage and found nothing worth doing.", TEMPLATE).problem())
                .isEqualTo("the answer holds no YAML task list");
        assertThat(SpawnedTasks.parse("The fake answer.\n", TEMPLATE).problem()).isNotNull();
        assertThat(SpawnedTasks.parse("Result: 3 areas, see below: nothing\n\n* one\n* two", TEMPLATE).entries()).isEmpty();
        assertThat(SpawnedTasks.parse("  \n", TEMPLATE).problem()).isEqualTo("the answer is empty");
        assertThat(SpawnedTasks.parse("```java\nint x = 1;\n```\n", TEMPLATE).problem()).isNotNull();

        Parsed nothingToDo = SpawnedTasks.parse("Nothing is worth doing this week.\n\n```yaml\n[]\n```\n", TEMPLATE);
        assertThat(nothingToDo.problem()).isNull();
        assertThat(nothingToDo.entries()).isEmpty();

        Parsed broken = SpawnedTasks.parse("```yaml\n- title: [unclosed\n  kind: chat\n```\n", TEMPLATE);
        assertThat(broken.problem()).isNull();
        assertThat(broken.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.label()).isEqualTo("YAML block 1");
            assertThat(entry.error()).startsWith("not valid YAML");
        });
    }

    @Test
    void thePromptInstructionShowsTheShapeTheParserReads() {
        String instruction = SpawnedTasks.promptInstruction(TEMPLATE, 5);

        assertThat(instruction).contains("at most 5").contains("```yaml").contains("- title:").contains("kind: code")
                .contains("prompt: |").contains("cost_percent").contains("A code task must name its repository");
        // The example in the instruction is itself a valid answer.
        Parsed example = SpawnedTasks.parse(instruction, TEMPLATE);
        assertThat(example.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.error()).isNull();
            assertThat(entry.task().kind()).isEqualTo(TaskKind.CODE);
            assertThat(entry.task().delivery()).isEqualTo(Delivery.PULL_REQUEST);
        });

        assertThat(SpawnedTasks.promptInstruction(template(new Task.Workspace("~/code/my-app", "main"), TEMPLATE.spawn()), 2))
                .contains("at most 2").contains("Leave workspace out to use ~/code/my-app.");
    }
}
