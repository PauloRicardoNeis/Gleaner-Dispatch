package com.gleanerdispatch.backlog;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * The follow-up tasks an evergreen template files ({@code output.spawn_tasks} in its file).
 * Two halves that must agree: {@link #promptInstruction} tells the agent which YAML to write,
 * and {@link #parse} reads that YAML back out of the agent's answer.
 *
 * <p>The answer is text written by a model, so nothing in it is trusted. Only the fields a
 * follow-up task may set are read. Tier, route and "waits for review" always come from the
 * template, the template becomes the task's {@code parent}, and a follow-up task can never be
 * evergreen or file tasks itself. Whether a task is otherwise valid (a real route, a
 * repository for a code task) is checked by {@link BacklogService#create}, like any task
 * that comes in through the API.
 */
public final class SpawnedTasks {

    /** A fenced block in a markdown answer: group 1 is the language after the fence, group 2 the content. */
    private static final Pattern FENCE =
            Pattern.compile("(?ms)^[ \\t]*```[ \\t]*([A-Za-z0-9_+-]*)[^\\r\\n]*\\r?\\n(.*?)^[ \\t]*```[ \\t]*\\r?$");

    /** More entries than this in one answer are not looked at; a template files a handful of tasks, not hundreds. */
    private static final int MAX_ENTRIES = 100;

    private SpawnedTasks() {
    }

    /**
     * One task definition found in the answer.
     *
     * @param label for messages: the title when it could be read, otherwise "task 3"
     * @param task  the task to file; null when the entry is not valid
     * @param error why the entry is not valid; null when it is
     */
    public record Entry(String label, NewTask task, String error) {
    }

    /**
     * What an answer holds.
     *
     * @param entries the task definitions, in the order they appear
     * @param problem why nothing could be read at all (no YAML in the answer), or null
     */
    public record Parsed(List<Entry> entries, String problem) {
    }

    /**
     * The text added to the end of a template's prompt when a run starts. It shows the exact
     * YAML the agent has to end its answer with.
     *
     * @param max the most tasks one run may file
     */
    public static String promptInstruction(Task template, int max) {
        String workspaceNote = template.workspace() != null
                ? "Leave workspace out to use " + template.workspace().repo() + "."
                : "A code task must name its repository in workspace.repo.";
        return """


                ---
                How to hand over follow-up tasks (this part was added by Gleaner Dispatch)

                End your answer with one fenced YAML block that holds a list of the tasks you propose,
                at most %d. Each task has exactly this shape:

                ```yaml
                - title: One line that says what to do
                  kind: code               # code (changes to a repository) or chat (a written answer)
                  prompt: |
                    The full instructions for the agent that will do the task.
                    It will not see this conversation, so include everything it needs.
                  workspace:               # code tasks only
                    repo: /path/to/the/repository
                    base_branch: main
                  delivery: pull_request   # code tasks only: branch, commit or pull_request
                  estimate:
                    cost_percent: 5        # your guess: the share of a weekly usage window one run costs
                    max_minutes: 30        # time limit for one run
                ```

                title, kind and prompt are required. Leave out what does not apply and use no other keys.
                %s
                If nothing is worth doing, end with an empty list: []
                """.formatted(max, workspaceNote).stripTrailing() + "\n";
    }

    /**
     * Finds the task definitions in an agent's answer. Accepted: one or more YAML documents
     * (separated by {@code ---}), a YAML list of tasks, or a block {@code tasks:} with such a
     * list. When the answer has fenced blocks marked {@code yaml}, only those are read; when
     * it has none of those but fenced blocks with no language, those are read; with no such
     * blocks at all the whole answer must be YAML.
     *
     * @param template the task whose run wrote the answer; its {@code spawn} settings must be set
     */
    public static Parsed parse(String answer, Task template) {
        if (template.spawn() == null) {
            throw new IllegalArgumentException("Task '" + template.id() + "' has no output.spawn_tasks settings.");
        }
        if (answer == null || answer.isBlank()) {
            return new Parsed(List.of(), "the answer is empty");
        }
        List<Object> found = new ArrayList<>();
        List<Entry> entries = new ArrayList<>();
        boolean sawYaml = false;

        List<String[]> blocks = fencedBlocks(answer);
        if (blocks.isEmpty()) {
            try {
                sawYaml = collect(loadAll(answer), found);
            } catch (YAMLException e) {
                // Prose is rarely valid YAML; fall through to "nothing found".
            }
        } else {
            int number = 0;
            for (String[] block : blocks) {
                number++;
                boolean markedYaml = !block[0].isEmpty();
                try {
                    sawYaml |= collect(loadAll(block[1]), found);
                } catch (YAMLException e) {
                    if (markedYaml) {
                        sawYaml = true;
                        entries.add(new Entry("YAML block " + number, null, "not valid YAML: " + oneLine(e.getMessage())));
                    }
                    // An unmarked block that is not YAML is something else (a shell command, a log): not ours.
                }
            }
        }
        if (!sawYaml) {
            return new Parsed(List.of(), "the answer holds no YAML task list");
        }
        int number = 0;
        for (Object item : found) {
            number++;
            if (number > MAX_ENTRIES) {
                entries.add(new Entry("task " + number + " and later", null,
                        "ignored: more than " + MAX_ENTRIES + " entries in one answer"));
                break;
            }
            entries.add(entry(item, number, template));
        }
        return new Parsed(List.copyOf(entries), null);
    }

    /** The content of every fenced block that may hold YAML, as pairs of {language, content}. */
    private static List<String[]> fencedBlocks(String answer) {
        List<String[]> marked = new ArrayList<>();
        List<String[]> unmarked = new ArrayList<>();
        Matcher fence = FENCE.matcher(answer);
        while (fence.find()) {
            String language = fence.group(1).toLowerCase(Locale.ROOT);
            if (language.equals("yaml") || language.equals("yml")) {
                marked.add(new String[] { language, fence.group(2).stripIndent() });
            } else if (language.isEmpty()) {
                unmarked.add(new String[] { language, fence.group(2).stripIndent() });
            }
        }
        // Blocks without a language are often shell output; they are only read when no block says "yaml".
        return marked.isEmpty() ? unmarked : marked;
    }

    private static Iterable<Object> loadAll(String yamlText) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        // SafeConstructor only builds maps, lists, strings, numbers, booleans and dates, never arbitrary classes.
        List<Object> documents = new ArrayList<>();
        new Yaml(new SafeConstructor(options)).loadAll(yamlText).forEach(documents::add);
        return documents;
    }

    /**
     * Sorts YAML documents into task entries: a list contributes its items, a block
     * {@code tasks: [...]} the items of that list, any other block is one task.
     *
     * @return true when at least one document was a list or a block (even an empty list), so
     *         the answer did hold YAML meant for us
     */
    private static boolean collect(Iterable<Object> documents, List<Object> found) {
        boolean sawYaml = false;
        for (Object document : documents) {
            if (document instanceof List<?> list) {
                found.addAll(list);
                sawYaml = true;
            } else if (document instanceof Map<?, ?> map) {
                if (map.size() == 1 && map.get("tasks") instanceof List<?> list) {
                    found.addAll(list);
                } else {
                    found.add(map);
                }
                sawYaml = true;
            }
            // A bare word or sentence is also "valid YAML"; it is not a task list.
        }
        return sawYaml;
    }

    /** Reads one entry. Never throws: a bad entry comes back with its error. */
    private static Entry entry(Object item, int number, Task template) {
        String label = "task " + number;
        try {
            if (!(item instanceof Map<?, ?>)) {
                throw new InvalidConfigException("it must be a block of 'key: value' lines");
            }
            YamlMap yaml = YamlMap.of(item, "");
            String title = yaml.requiredString("title");
            label = "'" + title + "'";
            String id = yaml.string("id");
            TaskKind kind = EnumText.parse(TaskKind.class, yaml.string("kind"), "kind");
            if (kind == null) {
                throw new InvalidConfigException("kind is required (code or chat)");
            }
            String prompt = yaml.requiredString("prompt");
            Integer rank = yaml.integer("rank");

            Task.Workspace workspace = null;
            YamlMap workspaceYaml = yaml.map("workspace");
            if (workspaceYaml != null) {
                workspace = new Task.Workspace(workspaceYaml.requiredString("repo"), workspaceYaml.string("base_branch"));
                workspaceYaml.rejectUnknownKeys();
            } else if (kind == TaskKind.CODE) {
                workspace = template.workspace();
            }
            Delivery delivery = EnumText.parse(Delivery.class, yaml.string("delivery"), "delivery");
            Double costPercent = null;
            Integer maxMinutes = null;
            YamlMap estimate = yaml.map("estimate");
            if (estimate != null) {
                costPercent = estimate.number("cost_percent");
                maxMinutes = estimate.integer("max_minutes");
                estimate.rejectUnknownKeys();
            }
            Instant deadline = TaskFileReader.deadline(yaml.raw("deadline"));

            if (yaml.raw("output") != null) {
                throw new InvalidConfigException("output is not allowed: a follow-up task cannot file tasks itself");
            }
            if (yaml.raw("every") != null) {
                throw new InvalidConfigException("every is not allowed: a follow-up task cannot be evergreen");
            }
            // The template decides these, whatever the answer says.
            for (String decidedByTemplate : List.of("tier", "route", "needs_review", "parent", "source", "enabled")) {
                yaml.raw(decidedByTemplate);
            }
            yaml.rejectUnknownKeys();

            Task.Spawn spawn = template.spawn();
            return new Entry(label, new NewTask(id, title, spawn.tier(), rank, kind, prompt, workspace, delivery,
                    costPercent, maxMinutes, spawn.routeId(), deadline, null, null, spawn.needsReview(), null, template.id(),
                    TaskSource.API), null);
        } catch (IllegalArgumentException e) {
            return new Entry(label, null, e.getMessage());
        }
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }
}
