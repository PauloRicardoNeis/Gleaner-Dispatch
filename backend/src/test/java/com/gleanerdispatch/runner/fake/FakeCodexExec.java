package com.gleanerdispatch.runner.fake;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;

/**
 * A stand-in for {@code codex exec}, the Codex CLI's headless mode. Like the real one, it
 * reads the prompt from standard input, works in the current folder, prints one JSON event per
 * line, and writes its final message to the file named after {@code --output-last-message}.
 * It honours the sandbox it is given: with {@code --sandbox read-only} it writes nothing into
 * its folder. A keyword in the prompt picks what it does:
 *
 * <pre>
 *   FAKE_FAIL      print a failed turn and exit with code 1
 *   FAKE_NOCHANGE  finish fine without touching any file
 *   FAKE_NOANSWER  finish fine without a final message
 *   (anything else) write the prompt to gleaner-fake.txt and leave it uncommitted
 * </pre>
 *
 * ({@link FakeCodex} plays the other side of Codex, {@code codex app-server}, for the usage collector.)
 */
public final class FakeCodexExec {

    private FakeCodexExec() {
    }

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        List<String> arguments = List.of(args);
        if (arguments.isEmpty() || !arguments.get(0).equals("exec")) {
            System.err.print("fake codex: only 'exec' is played here\n");
            System.exit(64);
        }
        String prompt = new String(System.in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();

        // The first line shows the tests which arguments and environment variables arrived.
        out.print("{\"type\":\"thread.started\",\"thread_id\":\"fake-thread\",\"fake_args\":%s,\"fake_env\":%s}\n".formatted(
                json(String.join(" ", args)), json(String.join(" ", new TreeSet<>(System.getenv().keySet())))));
        out.print("{\"type\":\"turn.started\"}\n");

        if (prompt.contains("FAKE_FAIL")) {
            System.err.print("fake codex: something broke\n");
            System.err.flush();
            out.print("{\"type\":\"turn.failed\",\"error\":{\"message\":\"The fake agent failed on purpose.\"}}\n");
            System.exit(1);
        }
        boolean readOnly = valueAfter(arguments, "--sandbox").equals("read-only");
        if (!readOnly && !prompt.contains("FAKE_NOCHANGE")) {
            Files.writeString(Path.of("gleaner-fake.txt"), prompt);
        }
        if (!prompt.contains("FAKE_NOANSWER")) {
            out.print("{\"type\":\"item.completed\",\"item\":{\"id\":\"item_0\",\"type\":\"agent_message\",\"text\":\"The fake answer.\"}}\n");
            Files.writeString(Path.of(valueAfter(arguments, "--output-last-message")), "The fake answer.");
        }
        out.print("{\"type\":\"turn.completed\",\"usage\":{\"input_tokens\":10,\"output_tokens\":5}}\n");
    }

    /** The argument that follows {@code flag}, or an empty string when the flag is not there. */
    private static String valueAfter(List<String> arguments, String flag) {
        int at = arguments.indexOf(flag);
        return at >= 0 && at + 1 < arguments.size() ? arguments.get(at + 1) : "";
    }

    /** The text as a JSON string. Enough for what this program prints. */
    private static String json(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "\\n")
                .replace("\t", "\\t") + "\"";
    }
}
