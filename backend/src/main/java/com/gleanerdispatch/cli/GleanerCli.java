package com.gleanerdispatch.cli;

import java.io.PrintStream;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code gleaner} command line. It reads the command and its options, asks the running
 * backend over HTTP and prints the answer as text. It returns an exit code instead of ending
 * the process, so tests can call it: 0 for success, 1 when the backend is not running or
 * refused, 2 when the command was typed wrongly.
 *
 * <p>The list of commands is the {@link #COMMANDS} table below; the help text is made from it.
 */
public final class GleanerCli {

    private static final String DEFAULT_HOST = "http://127.0.0.1:";
    private static final String DEFAULT_PORT = "8080";
    private static final Set<String> GLOBAL_VALUE_OPTIONS = Set.of("url");
    private static final Set<String> GLOBAL_FLAGS = Set.of("json", "help");

    /** What a command does once its words are sorted. */
    private interface Action {
        void run(CliContext ctx, CliArgs args);
    }

    /**
     * One command.
     *
     * @param usage        the arguments and options as shown in the help, without the command name
     * @param summary      one line for the command list
     * @param notes        extra help lines for {@code <command> --help}
     * @param valueOptions options that take a value, without the dashes
     * @param flags        switches without a value
     * @param minArgs      fewest plain arguments
     * @param maxArgs      most plain arguments
     */
    private record Command(String name, String usage, String summary, List<String> notes, Set<String> valueOptions,
            Set<String> flags, int minArgs, int maxArgs, Action action) {
    }

    private static final List<Command> COMMANDS = List.of(
            new Command("status", "", "Usage, forecast and dispatch state of every plan and window",
                    List.of("Columns: how much of the window is used, the time to its reset, how old the latest",
                            "reading is and where it came from, the forecast leftover at the reset (pessimistic /",
                            "middle / optimistic), how much may be spent now, and whether the forecast can be trusted."),
                    Set.of(), Set.of(), 0, 0, UsageCommands::status),
            new Command("sample", "<windowId> <usedPercent> [--resets-at <time>] [--note <text>]",
                    "Record a usage reading by hand",
                    List.of("Example: gleaner sample claude-max.five_hour 37 --resets-at 2026-11-30T19:00:00Z",
                            "A time without Z or an offset (2026-11-30T19:00) is local time."),
                    Set.of("resets-at", "note"), Set.of(), 2, 2, UsageCommands::sample),
            new Command("events", "[--limit <n>]", "The event log: ticks, collector failures, config errors",
                    List.of("Shows the newest 20 unless --limit says otherwise. The backend keeps the last 100 on offer."),
                    Set.of("limit"), Set.of(), 0, 0, UsageCommands::events),
            new Command("collectors", "", "How each usage source is doing", List.of(),
                    Set.of(), Set.of(), 0, 0, UsageCommands::collectors),

            new Command("tasks", "[--status <status>] [--tier <tier>]", "List the backlog",
                    List.of("Status: needs_review, ready, running, done, failed, cancelled, paused, removed.",
                            "Tier: scheduled, backlog, evergreen. Without --status, everything except removed tasks."),
                    Set.of("status", "tier"), Set.of(), 0, 0, TaskCommands::tasks),
            new Command("task", "<id>", "Show one task", List.of(),
                    Set.of(), Set.of(), 1, 1, TaskCommands::task),
            new Command("add-task",
                    "--title <text> --kind code|chat (--prompt <text> | --prompt-file <file>) [options]",
                    "File a new task",
                    List.of("Options:",
                            "  --id <slug>            task id; made from the title when left out",
                            "  --tier <tier>          scheduled, backlog (default) or evergreen",
                            "  --rank <n>             lower runs first within the tier (default 100)",
                            "  --repo <path>          the repository to work in; required for code tasks",
                            "  --base-branch <name>   branch new work starts from (default main)",
                            "  --delivery <how>       branch, commit, pull_request, cloud_agent or file",
                            "  --cost <n>             your guess of one run's cost, in percent of a weekly window",
                            "  --max-minutes <n>      time limit for one run",
                            "  --route <id>           which executors may take it",
                            "  --every <interval>     evergreen only: shortest time between runs, such as 7d or 12h",
                            "  --deadline <when>      2026-12-15 or 2026-12-15T18:00:00Z",
                            "  --no-review            ready at once, instead of waiting for approve",
                            "",
                            "Example: gleaner add-task --title \"Fix the flaky login test\" --kind code \\",
                            "           --prompt \"Find out why LoginTest fails one run in ten.\" --repo ~/code/my-app"),
                    Set.of("id", "title", "kind", "prompt", "prompt-file", "tier", "rank", "repo", "base-branch",
                            "delivery", "cost", "max-minutes", "route", "every", "deadline"),
                    Set.of("no-review"), 0, 0, TaskCommands::addTask),
            new Command("edit-task", "<id> [options]", "Change a task; only the options you type change",
                    List.of("Options: the same as add-task (except --id), plus:",
                            "  --enable, --disable    let the dispatcher run it, or not",
                            "  --review, --no-review  whether it starts as needs_review (its status stays)",
                            "  --clear <fields>       back to the default: " + String.join(", ", TaskCommands.CLEARABLE.keySet()),
                            "",
                            "The backend rewrites the task's file. Not while the task runs.",
                            "Example: gleaner edit-task fix-the-flaky-login-test --title \"Fix the login test\" --clear deadline"),
                    Set.of("title", "kind", "prompt", "prompt-file", "tier", "rank", "repo", "base-branch",
                            "delivery", "cost", "max-minutes", "route", "every", "deadline", "clear"),
                    Set.of("enable", "disable", "review", "no-review"), 1, 1, TaskCommands::editTask),
            new Command("approve", "<id>", "Let a task that waits for review run", List.of(),
                    Set.of(), Set.of(), 1, 1, (ctx, args) -> TaskCommands.action(ctx, args, "approve")),
            new Command("cancel", "<id>", "Take a task out of the queue for good", List.of(),
                    Set.of(), Set.of(), 1, 1, (ctx, args) -> TaskCommands.action(ctx, args, "cancel")),
            new Command("pause-task", "<id>", "Set one task aside", List.of(),
                    Set.of(), Set.of(), 1, 1, (ctx, args) -> TaskCommands.action(ctx, args, "pause")),
            new Command("resume-task", "<id>", "Put a paused or failed task back in the queue", List.of(),
                    Set.of(), Set.of(), 1, 1, (ctx, args) -> TaskCommands.action(ctx, args, "resume")),
            new Command("rank", "<id> <n>", "Change a task's rank (lower runs first)", List.of(),
                    Set.of(), Set.of(), 2, 2, TaskCommands::rank),

            new Command("pause", "[planId] [--reason <text>]", "Stop starting new runs, for every plan or one",
                    List.of(), Set.of("reason"), Set.of(), 0, 1, DispatchCommands::pause),
            new Command("resume", "[planId]", "Start runs again", List.of(),
                    Set.of(), Set.of(), 0, 1, DispatchCommands::resume),
            new Command("dispatch", "[--limit <n>]", "The dispatcher's state and its latest decisions",
                    List.of("Shows the newest 10 decisions unless --limit says otherwise.",
                            "With --json the two answers are printed as {\"dispatch\": ..., \"decisions\": ...}."),
                    Set.of("limit"), Set.of(), 0, 0, DispatchCommands::dispatch),
            new Command("runs", "[--limit <n>]", "The latest runs", List.of("Shows 20 unless --limit says otherwise."),
                    Set.of("limit"), Set.of(), 0, 0, DispatchCommands::runs),
            new Command("run", "<id>", "Show one run", List.of(),
                    Set.of(), Set.of(), 1, 1, DispatchCommands::run),
            new Command("run-now", "<taskId> [--executor <id>]", "Run a task now instead of waiting for leftover quota",
                    List.of(), Set.of("executor"), Set.of(), 1, 1, DispatchCommands::runNow),
            new Command("cancel-run", "<id>", "Stop a run that is in progress", List.of(),
                    Set.of(), Set.of(), 1, 1, DispatchCommands::cancelRun));

    private GleanerCli() {
    }

    /**
     * True when these program arguments are for the command line rather than for the backend.
     * No arguments, {@code serve}, and Spring options such as {@code --server.port=9090}
     * start the backend; any other first word is a command (a misspelt one gets the usage text).
     */
    public static boolean handles(String[] args) {
        if (args.length == 0 || args[0].equals("serve")) {
            return false;
        }
        String first = args[0];
        if (first.startsWith("-")) {
            return first.equals("-h") || first.equals("--help") || first.equals("--json") || first.equals("--url")
                    || first.startsWith("--url=");
        }
        return true;
    }

    /** Runs one command against the real environment and returns the exit code. */
    public static int run(String[] args) {
        return run(args, System.getenv(), System.out, System.err, Clock.systemUTC(), ZoneId.systemDefault());
    }

    /**
     * Runs one command.
     *
     * @param env   environment variables; {@code GLEANER_URL} and {@code GLEANER_PORT} are read
     * @param out   where results go
     * @param err   where error messages go
     * @param clock "now", for "5 min ago"
     * @param zone  the time zone times are shown in
     * @return 0 for success, 1 for a failure, 2 for a mistyped command
     */
    static int run(String[] args, Map<String, String> env, PrintStream out, PrintStream err, Clock clock, ZoneId zone) {
        try {
            List<String> words = new ArrayList<>(List.of(args));
            String name = takeCommandName(words);
            if (name == null || name.equals("help")) {
                return help(words, name != null || words.contains("--help") || words.contains("-h"), out, err);
            }
            Command command = find(name);
            if (command == null) {
                err.println("Unknown command: " + name);
                err.println();
                err.print(usage());
                return 2;
            }
            CliArgs parsed = CliArgs.parse(words, union(GLOBAL_VALUE_OPTIONS, command.valueOptions()),
                    union(GLOBAL_FLAGS, command.flags()));
            if (parsed.flag("help")) {
                out.print(commandHelp(command));
                return 0;
            }
            int count = parsed.positionals().size();
            if (count < command.minArgs() || count > command.maxArgs()) {
                throw CliException.usage(count < command.minArgs() ? "Something is missing." : "Too many arguments.");
            }
            Format format = new Format(clock, zone);
            CliContext ctx = new CliContext(new ApiClient(baseUrl(parsed.option("url"), env)), out, format, new JsonText(format));
            command.action().run(ctx, parsed);
            out.flush();
            return 0;
        } catch (CliException e) {
            out.flush();
            err.println(e.getMessage());
            if (e.exitCode() == 2) {
                Command command = find(commandNameIn(args));
                err.println(command != null ? "Usage: " + usageLine(command) : "Try: gleaner help");
            }
            return e.exitCode();
        }
    }

    /** {@code --url} wins, then {@code GLEANER_URL}, then 127.0.0.1 on {@code GLEANER_PORT} (8080 by default). */
    static String baseUrl(String urlOption, Map<String, String> env) {
        if (urlOption != null && !urlOption.isBlank()) {
            return urlOption;
        }
        String fromEnv = env.get("GLEANER_URL");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        String port = env.get("GLEANER_PORT");
        return DEFAULT_HOST + (port == null || port.isBlank() ? DEFAULT_PORT : port.trim());
    }

    /**
     * Removes and returns the command: the first word that is neither an option nor the value
     * of {@code --url}, so {@code gleaner --url http://host status} works too. Null when there is none.
     */
    private static String takeCommandName(List<String> words) {
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (word.equals("--url")) {
                i++;
            } else if (!word.startsWith("-")) {
                return words.remove(i);
            }
        }
        return null;
    }

    private static String commandNameIn(String[] args) {
        return takeCommandName(new ArrayList<>(List.of(args)));
    }

    private static Command find(String name) {
        return COMMANDS.stream().filter(command -> command.name().equals(name)).findFirst().orElse(null);
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> all = new LinkedHashSet<>(first);
        all.addAll(second);
        return all;
    }

    /** {@code gleaner help}, {@code gleaner help <command>}, or no command at all. */
    private static int help(List<String> words, boolean asked, PrintStream out, PrintStream err) {
        String topic = words.stream().filter(word -> !word.startsWith("-")).findFirst().orElse(null);
        if (topic != null) {
            Command command = find(topic);
            if (command == null) {
                err.println("Unknown command: " + topic);
                err.println();
                err.print(usage());
                return 2;
            }
            out.print(commandHelp(command));
            return 0;
        }
        if (asked) {
            out.print(usage());
            return 0;
        }
        err.print(usage());
        return 2;
    }

    private static String usageLine(Command command) {
        return ("gleaner " + command.name() + " " + command.usage()).strip();
    }

    private static String commandHelp(Command command) {
        StringBuilder text = new StringBuilder();
        text.append("Usage: ").append(usageLine(command)).append("\n\n");
        text.append(command.summary()).append(".\n");
        if (!command.notes().isEmpty()) {
            text.append('\n');
            command.notes().forEach(note -> text.append(note).append('\n'));
        }
        text.append('\n').append(globalOptions());
        return text.toString();
    }

    /** The full usage text: every command with its arguments and one line of explanation. */
    static String usage() {
        StringBuilder text = new StringBuilder();
        text.append("Usage: gleaner <command> [arguments] [--json] [--url <address>]\n\n");
        text.append("Talks to the Gleaner Dispatch backend running on this computer.\n\n");
        section(text, "Usage and forecast", "status", "sample", "events", "collectors");
        section(text, "Backlog", "tasks", "task", "add-task", "edit-task", "approve", "cancel", "pause-task", "resume-task", "rank");
        section(text, "Dispatch and runs", "pause", "resume", "dispatch", "runs", "run", "run-now", "cancel-run");
        text.append("Other\n");
        text.append("  help [command]\n      Show this text, or the details of one command (also: <command> --help)\n");
        text.append("  serve\n      Start the backend itself (the same as giving no command)\n\n");
        text.append(globalOptions());
        return text.toString();
    }

    private static void section(StringBuilder text, String title, String... names) {
        text.append(title).append('\n');
        for (String name : names) {
            Command command = find(name);
            text.append("  ").append((command.name() + " " + command.usage()).strip()).append('\n');
            text.append("      ").append(command.summary()).append('\n');
        }
        text.append('\n');
    }

    private static String globalOptions() {
        return """
                Options for every command:
                  --json            print the backend's answer as JSON instead of text
                  --url <address>   where the backend listens; otherwise the GLEANER_URL environment
                                    variable, otherwise http://127.0.0.1:8080 (or GLEANER_PORT)
                  --help, -h        explain the command
                """;
    }
}
