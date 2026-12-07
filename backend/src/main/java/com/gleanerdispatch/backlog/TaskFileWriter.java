package com.gleanerdispatch.backlog;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;

/**
 * Writes task files: the whole text of a file for a task filed or edited through the API, and
 * the one change that leaves the rest of an existing file alone (the rank). Files written here
 * are read back by {@link TaskFileReader} like any hand-written file.
 */
public final class TaskFileWriter {

    /** A top-level {@code rank:} line. Group 1 is the key and spacing, group 2 a trailing comment. */
    private static final Pattern RANK_LINE = Pattern.compile("(?m)^(rank:[ \\t]*)[^#\\r\\n]*?([ \\t]+#[^\\r\\n]*)?$");

    private TaskFileWriter() {
    }

    /**
     * The YAML text of a task, with keys in the same order as the examples in docs/tasks.md.
     * Used for a new task and for an edited one; either way the file is written in full.
     */
    public static String toYaml(String id, NewTask task) {
        Map<String, Object> yaml = new LinkedHashMap<>();
        yaml.put("id", id);
        yaml.put("title", task.title());
        putIfPresent(yaml, "tier", EnumText.of(task.tier()));
        putIfPresent(yaml, "rank", task.rank());
        putIfPresent(yaml, "kind", EnumText.of(task.kind()));
        putIfPresent(yaml, "every", task.every() == null ? null : Intervals.format(task.every()));
        putIfPresent(yaml, "deadline", task.deadline() == null ? null : task.deadline().toString());
        // A multi-line prompt that ends with a line break is written as a plain "|" block (the reader drops the break again).
        String prompt = task.prompt();
        yaml.put("prompt", prompt != null && prompt.contains("\n") && !prompt.endsWith("\n") ? prompt + "\n" : prompt);
        if (task.workspace() != null) {
            Map<String, Object> workspace = new LinkedHashMap<>();
            putIfPresent(workspace, "repo", task.workspace().repo());
            putIfPresent(workspace, "base_branch", task.workspace().baseBranch());
            yaml.put("workspace", workspace);
        }
        putIfPresent(yaml, "delivery", EnumText.of(task.delivery()));
        if (task.costPercent() != null || task.maxMinutes() != null) {
            Map<String, Object> estimate = new LinkedHashMap<>();
            putIfPresent(estimate, "cost_percent", task.costPercent());
            putIfPresent(estimate, "max_minutes", task.maxMinutes());
            yaml.put("estimate", estimate);
        }
        putIfPresent(yaml, "route", task.routeId());
        if (task.spawn() != null) {
            Map<String, Object> spawn = new LinkedHashMap<>();
            putIfPresent(spawn, "tier", EnumText.of(task.spawn().tier()));
            putIfPresent(spawn, "route", task.spawn().routeId());
            spawn.put("needs_review", task.spawn().needsReview());
            yaml.put("output", Map.of("spawn_tasks", spawn));
        }
        yaml.put("needs_review", task.needsReview() == null || task.needsReview());
        if (Boolean.FALSE.equals(task.enabled())) {
            yaml.put("enabled", false);
        }
        putIfPresent(yaml, "parent", task.parentTaskId());
        yaml.put("source", EnumText.of(task.source() != null ? task.source() : TaskSource.API));

        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setWidth(120);
        return new Yaml(new MultiLineRepresenter(options), options).dump(yaml);
    }

    /**
     * Returns the file text with the task's rank changed and everything else, comments included,
     * left alone: the top-level {@code rank:} line is replaced, or added at the end if there is none.
     */
    public static String withRank(String yamlText, int rank) {
        Matcher line = RANK_LINE.matcher(yamlText);
        if (line.find()) {
            String comment = line.group(2) != null ? line.group(2) : "";
            return yamlText.substring(0, line.start()) + line.group(1) + rank + comment + yamlText.substring(line.end());
        }
        String separator = yamlText.isEmpty() || yamlText.endsWith("\n") ? "" : "\n";
        return yamlText + separator + "rank: " + rank + "\n";
    }

    private static void putIfPresent(Map<String, Object> yaml, String key, Object value) {
        if (value != null) {
            yaml.put(key, value);
        }
    }

    /** Writes text with line breaks as a "|" block, the way prompts are written by hand. */
    private static final class MultiLineRepresenter extends Representer {

        MultiLineRepresenter(DumperOptions options) {
            super(options);
        }

        @Override
        protected Node representScalar(Tag tag, String value, DumperOptions.ScalarStyle style) {
            if (Tag.STR.equals(tag) && value.contains("\n")) {
                return super.representScalar(tag, value, DumperOptions.ScalarStyle.LITERAL);
            }
            return super.representScalar(tag, value, style);
        }
    }
}
