package com.gleanerdispatch.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gleanerdispatch.GleanerDispatchApplication;

/**
 * What happens around the commands: help, mistyped commands, a backend that is not running,
 * a backend that says no, and the promise that a command never starts Spring.
 */
class CliBehaviourTest {

    private final FakeBackend backend = new FakeBackend();

    @AfterEach
    void stop() {
        backend.close();
    }

    @Test
    void helpListsEveryCommand() {
        FakeBackend.Result result = backend.run("help");

        assertThat(result.exitCode()).isZero();
        assertThat(result.out()).startsWith("Usage: gleaner <command>");
        for (String command : new String[] { "status", "sample <windowId> <usedPercent>", "events", "collectors", "tasks",
                "task <id>", "add-task", "approve <id>", "cancel <id>", "pause-task <id>", "resume-task <id>",
                "rank <id> <n>", "pause [planId]", "resume [planId]", "dispatch", "runs", "run <id>",
                "run-now <taskId>", "cancel-run <id>", "help [command]", "serve" }) {
            assertThat(result.out()).contains("\n  " + command);
        }
        assertThat(backend.run("--help").out()).isEqualTo(result.out());
        assertThat(backend.requests()).isEmpty();
    }

    @Test
    void everyCommandExplainsItselfWithoutCallingTheBackend() {
        FakeBackend.Result result = backend.run("add-task", "--help");

        assertThat(result.exitCode()).isZero();
        assertThat(result.out()).startsWith("Usage: gleaner add-task --title <text> --kind code|chat")
                .contains("--no-review").contains("Options for every command:");
        assertThat(backend.run("help", "add-task").out()).isEqualTo(result.out());
        assertThat(backend.run("sample", "-h").out()).startsWith("Usage: gleaner sample <windowId> <usedPercent>");
        assertThat(backend.requests()).isEmpty();
    }

    @Test
    void anUnknownCommandPrintsTheUsageAndExitsWithTwo() {
        FakeBackend.Result result = backend.run("frobnicate");

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.out()).isEmpty();
        assertThat(result.err()).startsWith("Unknown command: frobnicate\n\nUsage: gleaner <command>");
        assertThat(backend.run("help", "frobnicate").exitCode()).isEqualTo(2);
    }

    @Test
    void wrongArgumentsExitWithTwoAndShowTheCommandsUsage() {
        FakeBackend.Result missing = backend.run("approve");
        FakeBackend.Result tooMany = backend.run("approve", "a", "b");
        FakeBackend.Result unknownOption = backend.run("tasks", "--colour");

        assertThat(missing.exitCode()).isEqualTo(2);
        assertThat(missing.err()).isEqualTo("Something is missing.\nUsage: gleaner approve <id>\n");
        assertThat(tooMany.exitCode()).isEqualTo(2);
        assertThat(tooMany.err()).startsWith("Too many arguments.");
        assertThat(unknownOption.exitCode()).isEqualTo(2);
        assertThat(unknownOption.err()).startsWith("Unknown option --colour\nUsage: gleaner tasks");
        assertThat(backend.requests()).isEmpty();
    }

    @Test
    void theAddressCanBeGivenWithTheUrlOptionBeforeOrAfterTheCommand() {
        backend.on("GET /api/tasks", "[]");
        Map<String, String> elsewhere = Map.of("GLEANER_URL", "http://127.0.0.1:1");

        assertThat(FakeBackend.runWith(elsewhere, "--url", backend.url(), "tasks").exitCode()).isZero();
        assertThat(FakeBackend.runWith(elsewhere, "tasks", "--url=" + backend.url() + "/").exitCode()).isZero();
        assertThat(backend.requests()).hasSize(2);
    }

    @Test
    void aBackendThatIsNotRunningGivesOneClearLine() throws Exception {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }

        FakeBackend.Result result = FakeBackend.runWith(Map.of("GLEANER_PORT", String.valueOf(freePort)), "status");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.out()).isEmpty();
        assertThat(result.err()).isEqualTo("Gleaner Dispatch is not running at http://127.0.0.1:" + freePort
                + ". Start it with: cd backend && ./gradlew bootRun\n");
    }

    @Test
    void anApiErrorPrintsItsDetailAndExitsWithOne() {
        backend.on("POST /api/tasks/tests-billing/approve", 409, """
                {"type": "about:blank", "title": "Conflict", "status": 409,
                 "detail": "Cannot approve task 'tests-billing': it is running (must be needs_review).",
                 "instance": "/api/tasks/tests-billing/approve"}
                """);
        backend.on("GET /api/tasks/nope", 404, "{\"title\": \"Not Found\", \"status\": 404, \"detail\": \"Unknown task 'nope'.\"}");

        FakeBackend.Result conflict = backend.run("approve", "tests-billing");
        FakeBackend.Result notFound = backend.run("task", "nope", "--json");

        assertThat(conflict.exitCode()).isEqualTo(1);
        assertThat(conflict.out()).isEmpty();
        assertThat(conflict.err()).isEqualTo("Cannot approve task 'tests-billing': it is running (must be needs_review).\n");
        assertThat(notFound.exitCode()).isEqualTo(1);
        assertThat(notFound.err()).isEqualTo("Unknown task 'nope'.\n");
    }

    @Test
    void anErrorWithoutADetailStillSaysWhatHappened() {
        backend.on("POST /api/usage/samples", 400,
                "{\"timestamp\": \"2026-11-30T12:00:00Z\", \"status\": 400, \"error\": \"Bad Request\", \"path\": \"/api/usage/samples\"}");
        backend.on("GET /api/tasks", 500, "<html>boom</html>");

        assertThat(backend.run("sample", "w.daily", "5").err()).isEqualTo("The backend refused the request: HTTP 400 Bad Request.\n");
        FakeBackend.Result broken = backend.run("tasks");
        assertThat(broken.exitCode()).isEqualTo(1);
        assertThat(broken.err()).isEqualTo("The backend answered HTTP 500: <html>boom</html>\n");
    }

    /**
     * Starts the real {@code main} in a separate Java process, as {@code java -jar} would, and
     * checks that it answered from the fake backend and ended with exit code 0. Had Spring
     * started, the output would carry its banner and log, and the process would keep running.
     */
    @Test
    void mainWithACommandAnswersWithoutStartingSpring(@TempDir Path folder) throws Exception {
        backend.on("GET /api/status", "{\"lastTickAt\": \"2026-11-30T11:57:00Z\", \"plans\": []}");

        Path out = folder.resolve("out.txt");
        Path err = folder.resolve("err.txt");
        Process status = main(folder, out, err, "status");
        assertThat(status.waitFor(60, TimeUnit.SECONDS)).as("the command ended on its own").isTrue();

        String printed = Files.readString(out);
        assertThat(status.exitValue()).isZero();
        assertThat(printed).startsWith("Gleaner Dispatch at " + backend.url()).contains("Last tick: ");
        assertThat(printed + Files.readString(err)).doesNotContain("Spring").doesNotContain("Started GleanerDispatchApplication")
                .doesNotContain("Tomcat");
        // No database folder either: the backend would have created its data folder on startup.
        assertThat(folder.resolve("data")).doesNotExist();

        Process unknown = main(folder, out, err, "frobnicate");
        assertThat(unknown.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(unknown.exitValue()).isEqualTo(2);
        assertThat(Files.readString(err)).contains("Unknown command: frobnicate");
    }

    private Process main(Path folder, Path out, Path err, String... args) throws Exception {
        java.util.List<String> command = new java.util.ArrayList<>(java.util.List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                GleanerDispatchApplication.class.getName()));
        command.addAll(java.util.List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(folder.toFile())
                .redirectOutput(out.toFile())
                .redirectError(err.toFile())
                .redirectInput(ProcessBuilder.Redirect.from(new File(System.getProperty("os.name").startsWith("Windows") ? "NUL" : "/dev/null")));
        builder.environment().put("GLEANER_URL", backend.url());
        builder.environment().put("GLEANER_DATA_DIR", folder.resolve("data").toString());
        return builder.start();
    }
}
