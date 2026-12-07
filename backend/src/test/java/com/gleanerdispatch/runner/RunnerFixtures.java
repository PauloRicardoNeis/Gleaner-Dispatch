package com.gleanerdispatch.runner;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.test.context.DynamicPropertyRegistry;

import com.gleanerdispatch.runner.fake.FakeClaude;
import com.gleanerdispatch.runner.fake.FakeCodexExec;
import com.gleanerdispatch.runner.fake.FakeGh;
import com.gleanerdispatch.runner.fake.JavaProgram;

/**
 * Helpers for the runner tests: throw-away folders, a throw-away git repository, and the fake
 * {@code claude}, {@code codex} and {@code gh} programs from {@link com.gleanerdispatch.runner.fake}. Nothing
 * here touches a real sign-in or the network.
 */
public final class RunnerFixtures {

    /** Stands for a Codex that is not installed; a real {@code codex} on the PATH must never be started by a test. */
    private static final List<String> NO_CODEX = List.of("no-such-codex");

    private RunnerFixtures() {
    }

    /** A new empty folder under build/test-data, as an absolute path. */
    public static Path tempDir(String prefix) {
        try {
            Path parent = Path.of("build/test-data").toAbsolutePath().normalize();
            Files.createDirectories(parent);
            return Files.createTempDirectory(parent, prefix);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The command for the fake {@code claude}. */
    public static List<String> fakeClaude() {
        return JavaProgram.command(FakeClaude.class);
    }

    /** The command for the fake {@code codex}, which only knows {@code codex exec}. */
    public static List<String> fakeCodex() {
        return JavaProgram.command(FakeCodexExec.class);
    }

    /** The command for the fake {@code gh}, which writes the arguments it gets to {@code argumentsFile}. */
    public static List<String> fakeGh(Path argumentsFile) {
        return JavaProgram.command(FakeGh.class, argumentsFile.toString());
    }

    /** A command that cannot be started, for a program that is "not installed". */
    public static List<String> missingProgram(Path dir, String name) {
        return List.of(dir.resolve(name).toString());
    }

    /** Sets a command setting such as {@code gleaner.runner.claude-code.command}, one list item per word. */
    public static void register(DynamicPropertyRegistry registry, String setting, List<String> command) {
        for (int i = 0; i < command.size(); i++) {
            String word = command.get(i);
            registry.add(setting + "[" + i + "]", () -> word);
        }
    }

    /** A new git repository in {@code dir/repo} with one commit on {@code main} (a README.md). */
    public static Path newRepo(Path dir) {
        try {
            Path repo = Files.createDirectories(dir.resolve("repo"));
            git(repo, "init", "-q", "-b", "main");
            git(repo, "config", "user.name", "Test Owner");
            git(repo, "config", "user.email", "owner@example.com");
            git(repo, "config", "commit.gpgsign", "false");
            Files.writeString(repo.resolve("README.md"), "# My app\n");
            git(repo, "add", "-A");
            git(repo, "commit", "-q", "-m", "First commit");
            return repo;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Runs git in {@code dir}, fails the test when git fails, and returns what it printed (trimmed). */
    public static String git(Path dir, String... arguments) {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(arguments));
        try {
            Process process = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
            process.getOutputStream().close();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (!process.waitFor(2, TimeUnit.MINUTES) || process.exitValue() != 0) {
                throw new AssertionError("git " + String.join(" ", arguments) + " failed in " + dir + ":\n" + output);
            }
            return output;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /** Runner settings with the real defaults, except for the programs to start and a short kill grace. */
    public static RunnerProperties properties(List<String> claudeCommand, List<String> ghCommand, List<String> extraArgs) {
        return properties(claudeCode(claudeCommand, extraArgs), codex(NO_CODEX, List.of()), ghCommand);
    }

    /** The same for the Codex executor: {@code extraArgs} are Codex's, and Claude Code is "not installed". */
    public static RunnerProperties codexProperties(List<String> codexCommand, List<String> ghCommand, List<String> extraArgs) {
        return properties(claudeCode(List.of("no-such-claude"), List.of()), codex(codexCommand, extraArgs), ghCommand);
    }

    private static RunnerProperties properties(RunnerProperties.ClaudeCode claude, RunnerProperties.Codex codex,
            List<String> ghCommand) {
        return new RunnerProperties(2, Duration.ofSeconds(2), List.of("git"), ghCommand, Duration.ofMinutes(2),
                List.of("PATH", "HOME", "LANG"), claude, codex);
    }

    private static RunnerProperties.ClaudeCode claudeCode(List<String> command, List<String> extraArgs) {
        return new RunnerProperties.ClaudeCode(
                command, "stream-json", 40, "acceptEdits",
                List.of("Read", "Edit", "Write", "Glob", "Grep", "Bash(git status *)", "Bash(git diff *)",
                        "Bash(git log *)", "Bash(git add *)", "Bash(git commit *)"),
                "dontAsk", List.of("Read", "Glob", "Grep", "WebSearch", "WebFetch"), List.of("WebSearch", "WebFetch"),
                "dontAsk", List.of("Read", "Write", "Edit", "Glob", "Grep", "WebSearch", "WebFetch"),
                List.of("Edit(./**)", "WebSearch", "WebFetch"),
                extraArgs, List.of("CLAUDE_CONFIG_DIR"));
    }

    private static RunnerProperties.Codex codex(List<String> command, List<String> extraArgs) {
        return new RunnerProperties.Codex(command, extraArgs, List.of("CODEX_HOME"));
    }

    /**
     * True while the process is really running. A process that has ended but was not yet
     * collected by its parent (a "zombie", which is what a killed grandchild can be for a
     * while) counts as not running.
     */
    public static boolean isRunning(long pid) {
        if (!ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
            return false;
        }
        Path stat = Path.of("/proc/" + pid + "/stat");
        try {
            if (Files.isReadable(stat)) {
                String text = Files.readString(stat);
                // Format: pid (name) STATE ...; the name may contain spaces, so look after the last ')'.
                return text.charAt(text.lastIndexOf(')') + 2) != 'Z';
            }
        } catch (IOException | RuntimeException e) {
            // the process went away while we looked
            return false;
        }
        return true;
    }

    /** Reads a pid that the fake claude wrote into a file. */
    public static long readPid(Path file) {
        try {
            return Long.parseLong(Files.readString(file).strip());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
