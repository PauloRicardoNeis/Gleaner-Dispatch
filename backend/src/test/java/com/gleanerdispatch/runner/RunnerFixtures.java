package com.gleanerdispatch.runner;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Helpers for the runner tests: throw-away folders, a throw-away git repository, and the fake
 * {@code claude} and {@code gh} programs from src/test/resources/fake-claude. Nothing here
 * touches a real Claude sign-in or the network.
 */
public final class RunnerFixtures {

    private static final Path SCRIPTS = Path.of("src/test/resources/fake-claude");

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

    /** Copies a script from the test resources into {@code dir} and makes it executable. Returns its path. */
    public static Path installScript(Path dir, String name) {
        try {
            Path target = dir.resolve(name);
            Files.copy(SCRIPTS.resolve(name), target, StandardCopyOption.REPLACE_EXISTING);
            if (!target.toFile().setExecutable(true)) {
                throw new IOException("Could not make " + target + " executable");
            }
            return target;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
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
    public static RunnerProperties properties(Path claudeBinary, String ghBinary, List<String> extraArgs) {
        RunnerProperties.ClaudeCode claude = new RunnerProperties.ClaudeCode(
                claudeBinary.toString(), "stream-json", 40, "acceptEdits",
                List.of("Read", "Edit", "Write", "Glob", "Grep", "Bash(git status *)", "Bash(git diff *)",
                        "Bash(git log *)", "Bash(git add *)", "Bash(git commit *)"),
                "dontAsk", List.of("Read", "Glob", "Grep", "WebSearch", "WebFetch"), List.of("WebSearch", "WebFetch"),
                extraArgs, List.of("PATH", "HOME"));
        return new RunnerProperties(2, Duration.ofSeconds(2), "git", ghBinary, Duration.ofMinutes(2), claude);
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
