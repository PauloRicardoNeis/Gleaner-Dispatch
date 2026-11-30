package com.gleanerdispatch.cli;

import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The dispatcher and run commands: pause and resume spending, show the dispatcher's state and
 * its latest decisions, list runs, start one now, cancel one. The shape of these answers is
 * not settled yet, so nothing here expects particular fields: answers are printed through
 * {@link JsonText}, which shows whatever is there.
 */
final class DispatchCommands {

    private static final int DEFAULT_LIMIT = 20;
    private static final int DEFAULT_DECISIONS = 10;

    /** Columns shown first in the runs table when the backend sends them. */
    private static final List<String> RUN_COLUMNS = List.of("id", "taskId", "task", "status", "state", "outcome",
            "executorId", "executor", "planId", "startedAt", "finishedAt", "endedAt", "costPercent");
    /** Columns shown first in the decisions table when the backend sends them. */
    private static final List<String> DECISION_COLUMNS = List.of("at", "decidedAt", "createdAt", "taskId", "task",
            "executorId", "executor", "planId", "windowId", "decision", "outcome", "action", "result", "reason");

    private DispatchCommands() {
    }

    /** POST /api/dispatch/pause with {"planId": ..., "reason": ...}; both are optional. */
    static void pause(CliContext ctx, CliArgs args) {
        ObjectNode request = ApiClient.newObject();
        String plan = args.positionals().isEmpty() ? null : args.positional(0);
        if (plan != null) {
            request.put("planId", plan);
        }
        if (args.option("reason") != null) {
            request.put("reason", args.option("reason"));
        }
        String body = ctx.api().post("/api/dispatch/pause", request);
        if (!ctx.printedRaw(args, body)) {
            ctx.printResult(plan == null ? "Dispatch is paused. Nothing new starts until: gleaner resume"
                    : "Dispatch is paused for plan " + plan + ". Undo with: gleaner resume " + plan, ApiClient.parse(body));
        }
    }

    /** POST /api/dispatch/resume with {"planId": ...}; optional. */
    static void resume(CliContext ctx, CliArgs args) {
        ObjectNode request = ApiClient.newObject();
        String plan = args.positionals().isEmpty() ? null : args.positional(0);
        if (plan != null) {
            request.put("planId", plan);
        }
        String body = ctx.api().post("/api/dispatch/resume", request);
        if (!ctx.printedRaw(args, body)) {
            ctx.printResult(plan == null ? "Dispatch is running again." : "Dispatch is running again for plan " + plan + ".",
                    ApiClient.parse(body));
        }
    }

    /** GET /api/dispatch, then GET /api/dispatch/decisions?limit= */
    static void dispatch(CliContext ctx, CliArgs args) {
        int limit = limit(args, DEFAULT_DECISIONS);
        String stateBody = ctx.api().get("/api/dispatch");
        String decisionsBody;
        try {
            decisionsBody = ctx.api().get("/api/dispatch/decisions?limit=" + limit);
        } catch (CliException e) {
            if (!e.missingFeature()) {
                throw e;
            }
            decisionsBody = null;
        }
        JsonNode state = ApiClient.parse(stateBody);
        JsonNode decisions = ApiClient.parse(decisionsBody);
        if (args.flag("json")) {
            // Two calls, so the two answers are printed as one object.
            ObjectNode both = ApiClient.newObject();
            both.set("dispatch", state);
            both.set("decisions", decisions);
            ctx.out().println(both);
            return;
        }
        ctx.out().println("Dispatch");
        ctx.print(ctx.text().describe(state, "  "));
        ctx.out().println();
        JsonNode list = JsonText.listIn(decisions);
        if (decisionsBody == null) {
            ctx.out().println("Latest decisions: this backend version does not have that feature yet.");
        } else if (list != null && list.isEmpty()) {
            ctx.out().println("Latest decisions: none yet.");
        } else {
            ctx.out().println("Latest decisions");
            ctx.print(list != null ? ctx.text().table(list, "  ", DECISION_COLUMNS) : ctx.text().describe(decisions, "  "));
        }
    }

    /** GET /api/runs?limit= */
    static void runs(CliContext ctx, CliArgs args) {
        String body = ctx.api().get("/api/runs?limit=" + limit(args, DEFAULT_LIMIT));
        if (ctx.printedRaw(args, body)) {
            return;
        }
        JsonNode answer = ApiClient.parse(body);
        JsonNode list = JsonText.listIn(answer);
        if (list == null) {
            ctx.print(ctx.text().describe(answer, ""));
        } else if (list.isEmpty()) {
            ctx.out().println("No runs yet.");
        } else {
            ctx.print(ctx.text().table(list, "", RUN_COLUMNS));
            ctx.out().println();
            ctx.out().println("Everything about one run: gleaner run <id>");
        }
    }

    /** GET /api/runs/{id} */
    static void run(CliContext ctx, CliArgs args) {
        String body = ctx.api().get("/api/runs/" + ApiClient.encode(args.positional(0)));
        if (!ctx.printedRaw(args, body)) {
            ctx.print(ctx.text().describe(ApiClient.parse(body), ""));
        }
    }

    /** POST /api/tasks/{id}/run-now with {"executorId": ...}; optional. */
    static void runNow(CliContext ctx, CliArgs args) {
        ObjectNode request = ApiClient.newObject();
        if (args.option("executor") != null) {
            request.put("executorId", args.option("executor"));
        }
        String body = ctx.api().post(TaskCommands.path(args.positional(0), "/run-now"), request);
        if (!ctx.printedRaw(args, body)) {
            ctx.printResult("Asked for a run of task " + args.positional(0) + " now.", ApiClient.parse(body));
        }
    }

    /** POST /api/runs/{id}/cancel */
    static void cancelRun(CliContext ctx, CliArgs args) {
        String body = ctx.api().post("/api/runs/" + ApiClient.encode(args.positional(0)) + "/cancel", null);
        if (!ctx.printedRaw(args, body)) {
            ctx.printResult("Asked to cancel run " + args.positional(0) + ".", ApiClient.parse(body));
        }
    }

    private static int limit(CliArgs args, int fallback) {
        Integer asked = args.intOption("limit");
        if (asked != null && asked < 1) {
            throw CliException.usage("--limit must be at least 1");
        }
        return asked == null ? fallback : asked;
    }
}
