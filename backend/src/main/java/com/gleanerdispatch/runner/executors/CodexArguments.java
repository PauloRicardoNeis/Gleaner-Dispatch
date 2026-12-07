package com.gleanerdispatch.runner.executors;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The rule about which Codex arguments the settings may not contain: everything that sets,
 * widens or switches off the sandbox or the approvals. Those are the runner's to decide, and
 * it puts them on the command line itself.
 *
 * <p>The arguments are read the way Codex's own command line parser reads them, by flag name
 * and by the key of a configuration override, never by searching for words. So
 * {@code -c sandbox_mode="danger-full-access"} is refused for its key, whatever the value and
 * however it is quoted, in every spelling: {@code -c key=value}, {@code -ckey=value},
 * {@code -c=key=value}, {@code --config key=value} and {@code --config=key=value}.
 *
 * <p>The flag names are those {@code codex --help} and {@code codex exec --help} of Codex CLI
 * 0.169.1 list, plus two older names. A flag a later version adds is not known here.
 */
final class CodexArguments {

    /** Long flags that choose the sandbox, the approvals, or the folders the agent may work in. */
    private static final Set<String> LONG_FLAGS = Set.of(
            "--sandbox", "--ask-for-approval", "--approve-for-me",
            "--dangerously-bypass-approvals-and-sandbox", "--dangerously-bypass-hook-trust",
            "--cd", "--add-dir", "--worktree", "--trust",
            "--yolo", "--full-auto"); // these two are not in the help; older names for the same switches
    /** The same as short flags: {@code -s} sandbox, {@code -a} approvals, {@code -C} working folder. Case matters. */
    private static final String SHORT_FLAGS = "saC";
    private static final String CONFIG_FLAG = "--config";
    private static final char CONFIG_SHORT_FLAG = 'c';
    /** A configuration key is refused when any part of its dotted path starts with one of these. */
    private static final List<String> CONFIG_KEYS = List.of("sandbox", "approval", "permission", "default_permission");

    private CodexArguments() {
    }

    /**
     * @param arguments arguments from the settings, in order
     * @return the first one that is not allowed (a configuration override together with its
     *         value), or null when all are fine
     */
    static String firstForbidden(List<String> arguments) {
        for (int i = 0; i < arguments.size(); i++) {
            String argument = arguments.get(i);
            String next = i + 1 < arguments.size() ? arguments.get(i + 1) : "";
            if (argument.startsWith("--") && argument.length() > 2) {
                int equals = argument.indexOf('=');
                String name = equals < 0 ? argument : argument.substring(0, equals);
                // A parser may accept a flag cut short, so a beginning of a refused name is refused too.
                if (LONG_FLAGS.stream().anyMatch(flag -> flag.startsWith(name))) {
                    return argument;
                }
                if (CONFIG_FLAG.startsWith(name)) {
                    String override = equals < 0 ? next : argument.substring(equals + 1);
                    if (isForbiddenOverride(override)) {
                        return equals < 0 ? argument + " " + next : argument;
                    }
                }
            } else if (argument.startsWith("-") && argument.length() > 1 && !argument.startsWith("--")) {
                // Short flags. The value may be attached (-sread-only), follow an equals sign, or be the next argument.
                char flag = argument.charAt(1);
                if (SHORT_FLAGS.indexOf(flag) >= 0) {
                    return argument;
                }
                if (flag == CONFIG_SHORT_FLAG) {
                    String attached = argument.substring(2);
                    String override = attached.isEmpty() ? next : attached.startsWith("=") ? attached.substring(1) : attached;
                    if (isForbiddenOverride(override)) {
                        return attached.isEmpty() ? argument + " " + next : argument;
                    }
                }
            }
        }
        return null;
    }

    /** True for a {@code key=value} override whose key is about the sandbox or the approvals. */
    private static boolean isForbiddenOverride(String override) {
        int equals = override.indexOf('=');
        String key = (equals < 0 ? override : override.substring(0, equals)).toLowerCase(Locale.ROOT);
        // TOML lets every part of a dotted key stand in quotes and be surrounded by spaces.
        return Stream.of(key.split("\\."))
                .map(part -> part.replaceAll("[\\s\"']", ""))
                .anyMatch(part -> CONFIG_KEYS.stream().anyMatch(part::startsWith));
    }
}
