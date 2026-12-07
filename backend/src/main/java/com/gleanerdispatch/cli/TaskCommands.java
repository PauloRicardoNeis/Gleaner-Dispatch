package com.gleanerdispatch.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The backlog commands: list tasks, show one, file a new one, edit one, and the owner's
 * buttons (approve, cancel, pause, resume, change rank). Each is one call to {@code /api/tasks}.
 */
final class TaskCommands {

    private TaskCommands() {
    }

    /** GET /api/tasks?status=&tier= */
    static void tasks(CliContext ctx, CliArgs args) {
        List<String> query = new ArrayList<>();
        if (args.option("status") != null) {
            query.add("status=" + ApiClient.encode(args.option("status")));
        }
        if (args.option("tier") != null) {
            query.add("tier=" + ApiClient.encode(args.option("tier")));
        }
        String body = ctx.api().get("/api/tasks" + (query.isEmpty() ? "" : "?" + String.join("&", query)));
        if (ctx.printedRaw(args, body)) {
            return;
        }
        JsonNode tasks = ApiClient.parse(body);
        if (tasks.isEmpty()) {
            ctx.out().println(query.isEmpty() ? "No tasks. Add one with: gleaner add-task --help" : "No tasks match.");
            return;
        }
        TextTable table = new TextTable("ID", "STATUS", "TIER", "RANK", "KIND", "COST", "ROUTE", "TITLE");
        for (JsonNode task : tasks) {
            String status = Format.word(UsageCommands.text(task, "status"));
            if (!task.path("enabled").asBoolean(true)) {
                status += " (disabled)";
            }
            table.row(
                    UsageCommands.text(task, "id"),
                    status,
                    Format.word(UsageCommands.text(task, "tier")),
                    UsageCommands.text(task, "rank"),
                    Format.word(UsageCommands.text(task, "kind")),
                    Format.percent(UsageCommands.number(task.path("estimate"), "costPercent")),
                    UsageCommands.text(task, "routeId"),
                    UsageCommands.text(task, "title"));
        }
        ctx.print(table.render());
    }

    /** GET /api/tasks/{id} */
    static void task(CliContext ctx, CliArgs args) {
        String body = ctx.api().get(path(args.positional(0), ""));
        if (!ctx.printedRaw(args, body)) {
            ctx.print(ctx.text().describe(ApiClient.parse(body), ""));
        }
    }

    /** POST /api/tasks */
    static void addTask(CliContext ctx, CliArgs args) {
        ObjectNode request = ApiClient.newObject();
        putIfGiven(request, "id", args.option("id"));
        request.put("title", required(args, "title"));
        request.put("kind", required(args, "kind"));
        String prompt = prompt(args, "add-task");
        if (prompt == null) {
            throw CliException.usage("add-task needs either --prompt or --prompt-file");
        }
        request.put("prompt", prompt);
        if (args.option("repo") == null && args.option("base-branch") != null) {
            throw CliException.usage("--base-branch needs --repo");
        }
        putDefinition(ctx, args, request);
        if (args.flag("no-review")) {
            request.put("needsReview", false);
        }
        String body = ctx.api().post("/api/tasks", request);
        if (ctx.printedRaw(args, body)) {
            return;
        }
        JsonNode task = ApiClient.parse(body);
        String id = UsageCommands.text(task, "id");
        String status = Format.word(UsageCommands.text(task, "status"));
        ctx.out().println("Added task " + id + " (" + status + ")."
                + ("needs_review".equals(status) ? " Approve it with: gleaner approve " + id : ""));
    }

    /** What {@code edit-task --clear} accepts, and the field of the request each one empties. */
    static final Map<String, String> CLEARABLE = clearable();

    /**
     * PATCH /api/tasks/{id} with only the fields given: the backend merges them into the task
     * (JSON Merge Patch), so everything not typed stays as it is. {@code --clear} sends null,
     * which takes a field back to its default.
     */
    static void editTask(CliContext ctx, CliArgs args) {
        ObjectNode request = ApiClient.newObject();
        putIfGiven(request, "title", args.option("title"));
        putIfGiven(request, "kind", args.option("kind"));
        putIfGiven(request, "prompt", prompt(args, "edit-task"));
        putDefinition(ctx, args, request);
        if (args.flag("enable") && args.flag("disable")) {
            throw CliException.usage("edit-task takes --enable or --disable, not both");
        }
        if (args.flag("enable") || args.flag("disable")) {
            request.put("enabled", args.flag("enable"));
        }
        if (args.flag("review") && args.flag("no-review")) {
            throw CliException.usage("edit-task takes --review or --no-review, not both");
        }
        if (args.flag("review") || args.flag("no-review")) {
            request.put("needsReview", args.flag("review"));
        }
        if (args.option("clear") != null) {
            for (String name : args.option("clear").split(",")) {
                String field = CLEARABLE.get(name.trim());
                if (field == null) {
                    throw CliException.usage("--clear takes " + String.join(", ", CLEARABLE.keySet()) + "; got \"" + name.trim() + "\"");
                }
                ObjectNode parent = request;
                String[] parts = field.split("\\.");
                for (int i = 0; i < parts.length - 1; i++) {
                    parent = parent.has(parts[i]) ? (ObjectNode) parent.get(parts[i]) : parent.putObject(parts[i]);
                }
                parent.putNull(parts[parts.length - 1]);
            }
        }
        if (request.isEmpty()) {
            throw CliException.usage("edit-task needs at least one option: what to change");
        }
        String body = ctx.api().patch(path(args.positional(0), ""), request);
        if (!ctx.printedRaw(args, body)) {
            ctx.out().println("Changed task " + UsageCommands.text(ApiClient.parse(body), "id") + ".");
        }
    }

    private static Map<String, String> clearable() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("rank", "rank");
        fields.put("base-branch", "workspace.baseBranch");
        fields.put("delivery", "delivery");
        fields.put("cost", "estimate.costPercent");
        fields.put("max-minutes", "estimate.maxMinutes");
        fields.put("route", "routeId");
        fields.put("deadline", "deadline");
        fields.put("every", "every");
        return Collections.unmodifiableMap(fields);
    }

    /** The definition options add-task and edit-task share, each only when it was typed. */
    private static void putDefinition(CliContext ctx, CliArgs args, ObjectNode request) {
        putIfGiven(request, "tier", args.option("tier"));
        if (args.intOption("rank") != null) {
            request.put("rank", args.intOption("rank"));
        }
        if (args.option("repo") != null || args.option("base-branch") != null) {
            ObjectNode workspace = request.putObject("workspace");
            putIfGiven(workspace, "repo", args.option("repo"));
            putIfGiven(workspace, "baseBranch", args.option("base-branch"));
        }
        putIfGiven(request, "delivery", args.option("delivery"));
        if (args.option("cost") != null || args.option("max-minutes") != null) {
            ObjectNode estimate = request.putObject("estimate");
            if (args.numberOption("cost") != null) {
                estimate.put("costPercent", args.numberOption("cost"));
            }
            if (args.intOption("max-minutes") != null) {
                estimate.put("maxMinutes", args.intOption("max-minutes"));
            }
        }
        putIfGiven(request, "routeId", args.option("route"));
        if (args.option("deadline") != null) {
            request.put("deadline", ctx.format().parseDeadline(args.option("deadline"), "--deadline").toString());
        }
        putIfGiven(request, "every", args.option("every"));
    }

    /** POST /api/tasks/{id}/approve, cancel, pause or resume. */
    static void action(CliContext ctx, CliArgs args, String action) {
        String body = ctx.api().post(path(args.positional(0), "/" + action), null);
        if (!ctx.printedRaw(args, body)) {
            JsonNode task = ApiClient.parse(body);
            ctx.out().println("Task " + UsageCommands.text(task, "id") + " is now "
                    + Format.word(UsageCommands.text(task, "status")) + ".");
        }
    }

    /** PATCH /api/tasks/{id} with {"rank": n} */
    static void rank(CliContext ctx, CliArgs args) {
        ObjectNode request = ApiClient.newObject();
        request.put("rank", CliArgs.wholeNumber(args.positional(1), "The rank"));
        String body = ctx.api().patch(path(args.positional(0), ""), request);
        if (!ctx.printedRaw(args, body)) {
            JsonNode task = ApiClient.parse(body);
            ctx.out().println("Task " + UsageCommands.text(task, "id") + " now has rank " + UsageCommands.text(task, "rank") + ".");
        }
    }

    static String path(String taskId, String suffix) {
        return "/api/tasks/" + ApiClient.encode(taskId) + suffix;
    }

    private static String required(CliArgs args, String option) {
        String value = args.option(option);
        if (value == null || value.isBlank()) {
            throw CliException.usage("add-task needs --" + option);
        }
        return value;
    }

    /**
     * The prompt from {@code --prompt}, or the content of the file named by {@code --prompt-file};
     * null when neither was given.
     */
    private static String prompt(CliArgs args, String command) {
        String inline = args.option("prompt");
        String file = args.option("prompt-file");
        if (inline != null && file != null) {
            throw CliException.usage(command + " needs either --prompt or --prompt-file");
        }
        if (file == null) {
            return inline;
        }
        try {
            return Files.readString(Path.of(file), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            throw CliException.failed("Cannot read the prompt file " + file + ": " + e);
        }
    }

    private static void putIfGiven(ObjectNode object, String field, String value) {
        if (value != null) {
            object.put(field, value);
        }
    }
}
