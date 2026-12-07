package com.gleanerdispatch.runner;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Turns a command from the settings into one the operating system starts as written: the
 * program found, and every argument arriving exactly as it is, with no shell in between.
 *
 * <p>On Linux and macOS there is nothing to do. Windows needs three things:
 * <ul>
 * <li><b>The program's file.</b> Windows only finds {@code claude} by itself when it is
 * {@code claude.exe}; tools installed with npm are {@code claude.cmd}. So the search path is
 * walked here, trying {@code .exe}, {@code .cmd} and {@code .bat}.</li>
 * <li><b>Quoting.</b> A Windows program gets one command-line string and splits it itself. Java
 * joins the arguments without escaping quotes, so {@code say "a b" now} would arrive as two
 * arguments. They are quoted here by the rules Windows programs split by.</li>
 * <li><b>Batch files.</b> A {@code .cmd} or {@code .bat} file is run by {@code cmd.exe}, which
 * reads {@code & | % "} and line breaks as syntax. An argument with one of those is refused
 * instead of passed on, so task text can never become a command.</li>
 * </ul>
 */
public final class Programs {

    private static final List<String> WINDOWS_EXTENSIONS = List.of(".exe", ".cmd", ".bat");
    private static final String UNSAFE_FOR_BATCH = "\"%&|<>^!\r\n";

    private Programs() {
    }

    /** A command cannot be started as asked. The message is written for the owner. */
    public static final class NotLaunchableException extends IOException {

        NotLaunchableException(String message) {
            super(message);
        }
    }

    /**
     * The command ready for {@link ProcessBuilder}. A program that is not found is left as it
     * is, so starting it fails with the system's own "not found".
     *
     * @param command      the program (a name to search for, or a path) followed by its arguments
     * @param pathVariable the search path, normally the daemon's {@code PATH}
     * @throws NotLaunchableException when the program is a batch file and an argument is not safe for one
     */
    public static List<String> launchable(List<String> command, String pathVariable) throws NotLaunchableException {
        return launchable(command, pathVariable, HostOs.current());
    }

    static List<String> launchable(List<String> command, String pathVariable, HostOs os) throws NotLaunchableException {
        String program = find(command.get(0), pathVariable, os).map(Path::toString).orElse(command.get(0));
        List<String> arguments = command.subList(1, command.size());
        List<String> ready = new ArrayList<>(List.of(program));
        if (!os.isWindows()) {
            ready.addAll(arguments);
        } else if (isBatchFile(program)) {
            for (String argument : arguments) {
                if (argument.chars().anyMatch(c -> UNSAFE_FOR_BATCH.indexOf(c) >= 0)) {
                    throw new NotLaunchableException(("%s is a batch file, and the argument '%s' cannot be passed to one safely."
                            + " Point the setting at the real program instead (an .exe, or node followed by the script).")
                            .formatted(program, shorten(argument)));
                }
            }
            ready.addAll(arguments); // Java quotes these itself, the way cmd.exe expects
        } else {
            arguments.forEach(argument -> ready.add(quoteForWindows(argument)));
        }
        return ready;
    }

    /**
     * Finds the program's file: the given path if it has a folder in it, otherwise the first
     * match in the folders of {@code pathVariable}. On Windows a name without an extension is
     * tried as {@code .exe}, {@code .cmd} and {@code .bat}.
     */
    public static Optional<Path> find(String program, String pathVariable) {
        return find(program, pathVariable, HostOs.current());
    }

    static Optional<Path> find(String program, String pathVariable, HostOs os) {
        if (program == null || program.isBlank()) {
            return Optional.empty();
        }
        List<String> names = os.isWindows() && !hasExtension(program)
                ? WINDOWS_EXTENSIONS.stream().map(extension -> program + extension).toList()
                : List.of(program);
        List<String> folders = new ArrayList<>();
        if (program.contains("/") || program.contains(File.separator)) {
            folders.add("");
        } else if (pathVariable != null) {
            folders.addAll(List.of(pathVariable.split(File.pathSeparator)));
            folders.removeIf(String::isBlank);
        }
        for (String folder : folders) {
            for (String name : names) {
                try {
                    Path candidate = Path.of(folder, name);
                    if (Files.isExecutable(candidate) && !Files.isDirectory(candidate)) {
                        return Optional.of(candidate);
                    }
                } catch (InvalidPathException e) {
                    // a broken entry in the search path; skip it
                }
            }
        }
        return Optional.empty();
    }

    /** True for a file that Windows hands to {@code cmd.exe} instead of running it directly. */
    public static boolean isBatchFile(String program) {
        String lower = program.toLowerCase(Locale.ROOT);
        return lower.endsWith(".cmd") || lower.endsWith(".bat");
    }

    /**
     * One argument as it must stand in a Windows command line so that the program reads it back
     * unchanged: in quotes when it has a space or a quote in it, quotes inside it escaped, and
     * backslashes doubled where they would otherwise escape a quote.
     */
    static String quoteForWindows(String argument) {
        if (!argument.isEmpty() && argument.chars().noneMatch(c -> c == ' ' || c == '\t' || c == '"')) {
            return argument;
        }
        StringBuilder quoted = new StringBuilder("\"");
        int backslashes = 0;
        for (char c : argument.toCharArray()) {
            if (c == '\\') {
                backslashes++;
                continue;
            }
            // Backslashes are literal unless a quote follows; then each needs doubling, and the quote one more.
            quoted.append("\\".repeat(c == '"' ? backslashes * 2 + 1 : backslashes)).append(c);
            backslashes = 0;
        }
        return quoted.append("\\".repeat(backslashes * 2)).append('"').toString();
    }

    private static boolean hasExtension(String program) {
        String name = program.substring(Math.max(program.lastIndexOf('/'), program.lastIndexOf('\\')) + 1);
        return name.lastIndexOf('.') > 0;
    }

    private static String shorten(String text) {
        String oneLine = text.strip().replaceAll("\\s+", " ");
        return oneLine.length() > 60 ? oneLine.substring(0, 60) + "…" : oneLine;
    }
}
