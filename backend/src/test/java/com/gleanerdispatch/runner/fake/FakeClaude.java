package com.gleanerdispatch.runner.fake;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;

/**
 * A stand-in for the Claude Code CLI. Like {@code claude -p}, it reads the prompt from standard
 * input, works in the current folder and prints one JSON object per line. A keyword in the
 * prompt picks what it does:
 *
 * <pre>
 *   FAKE_SLEEP     start a child process and hang forever (for the timeout and cancel tests)
 *   FAKE_FAIL      print an error result and exit with code 1
 *   FAKE_SPAWN     answer with a YAML list of follow-up tasks (for the spawn tests)
 *   FAKE_NOCHANGE  finish fine without touching any file
 *   FAKE_COMMIT    write gleaner-fake.txt and commit it itself, as a real agent may
 *   FAKE_ASSET     write report.md and images/chart.svg (names with spaces and accents too), as an asset run
 *   FAKE_LINK      like FAKE_ASSET, plus a link to a folder outside its own (a junction on Windows, a symbolic
 *                  link elsewhere, where a link to the file in it is added too); none of that may be delivered
 *   FAKE_ODDNAME   like FAKE_ASSET, plus a file whose name ends with a space
 *   FAKE_LINGER    like FAKE_ASSET, but it leaves a child process running when it exits
 *   (anything else) write the prompt to gleaner-fake.txt and leave it uncommitted
 * </pre>
 */
public final class FakeClaude {

    /** A markdown answer that ends with a YAML list of follow-up tasks: two good ones and one bad one. */
    private static final String SPAWN_ANSWER = """
            Two areas need work.

            ```yaml
            - title: Write tests for billing
              kind: chat
              prompt: |
                List the missing tests for billing.
                Be brief.
              estimate:
                cost_percent: 3
            - title: Broken entry
              kind: poem
              prompt: Hi.
            - title: Explain the flaky login test
              kind: chat
              prompt: Find out why LoginTest fails.
            ```

            That is all.""";

    private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win");

    private FakeClaude() {
    }

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        String prompt = new String(System.in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();

        // The first line shows the tests which arguments and environment variables arrived.
        out.print("{\"type\":\"system\",\"subtype\":\"init\",\"fake_args\":%s,\"fake_env\":%s}\n".formatted(
                json(String.join(" ", args)), json(String.join(" ", new TreeSet<>(System.getenv().keySet())))));

        if (prompt.contains("FAKE_SLEEP")) {
            Files.writeString(Path.of("fake-claude.pid"), ProcessHandle.current().pid() + "\n");
            Process child = new ProcessBuilder(JavaProgram.command(Sleeper.class))
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            Files.writeString(Path.of("fake-claude-child.pid"), child.pid() + "\n");
            child.waitFor();
        } else if (prompt.contains("FAKE_FAIL")) {
            System.err.print("fake claude: something broke\n");
            System.err.flush();
            out.print("{\"type\":\"result\",\"subtype\":\"error_during_execution\",\"is_error\":true,"
                    + "\"result\":\"The fake agent failed on purpose.\",\"num_turns\":1}\n");
            System.exit(1);
        } else if (prompt.contains("FAKE_SPAWN")) {
            out.print("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":%s,"
                    .formatted(json(SPAWN_ANSWER)) + "\"num_turns\":2,\"permission_denials\":[]}\n");
            return;
        } else if (prompt.contains("FAKE_NOCHANGE")) {
            // nothing to do
        } else if (prompt.contains("FAKE_ASSET") || prompt.contains("FAKE_LINK") || prompt.contains("FAKE_ODDNAME")
                || prompt.contains("FAKE_LINGER")) {
            Files.writeString(Path.of("report.md"), "# Report\n\n" + prompt + "\n");
            Files.createDirectories(Path.of("images"));
            Files.writeString(Path.of("images", "chart.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>\n");
            Files.writeString(Path.of("notas de ação.txt"), "ação\n");
            if (prompt.contains("FAKE_LINK")) {
                Path outside = Files.createDirectories(Path.of("..", "outside-secrets").toAbsolutePath().normalize());
                Path secret = outside.resolve("secret.txt");
                Files.writeString(secret, "not for the outbox\n");
                FileOddities.folderLink(Path.of("linked-folder"), outside);
                if (!WINDOWS) {
                    Files.createSymbolicLink(Path.of("secret-link.txt"), secret);
                }
            }
            if (prompt.contains("FAKE_ODDNAME")) {
                FileOddities.trailingSpaceFile(Path.of("").toAbsolutePath());
            }
            if (prompt.contains("FAKE_LINGER")) {
                Process child = new ProcessBuilder(JavaProgram.command(Sleeper.class))
                        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                // Noted outside its own folder, so the note is not one of the files it delivers.
                Files.writeString(Path.of("..", "lingering-child.pid"), child.pid() + "\n");
                // Long enough for the runner to notice the child while this process is still there.
                Thread.sleep(3000);
            }
        } else if (prompt.contains("FAKE_COMMIT")) {
            Files.writeString(Path.of("gleaner-fake.txt"), prompt);
            if (!git("add", "-A") || !git("commit", "-q", "-m", "Agent's own commit")) {
                System.exit(3);
            }
        } else {
            Files.writeString(Path.of("gleaner-fake.txt"), prompt);
        }
        out.print("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"The fake answer.\","
                + "\"num_turns\":3,\"permission_denials\":[]}\n");
    }

    private static boolean git(String... arguments) throws IOException, InterruptedException {
        List<String> command = new java.util.ArrayList<>(List.of("git"));
        command.addAll(List.of(arguments));
        return new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start().waitFor() == 0;
    }

    /** The text as a JSON string. Enough for what this program prints. */
    private static String json(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "\\n")
                .replace("\t", "\\t") + "\"";
    }
}
