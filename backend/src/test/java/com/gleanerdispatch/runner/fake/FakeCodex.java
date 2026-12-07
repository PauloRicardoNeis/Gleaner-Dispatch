package com.gleanerdispatch.runner.fake;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A stand-in for {@code codex}. Its first argument is a folder for its notes, its second what to play:
 *
 * <pre>
 *   app-server  answer the two requests of the rate-limits conversation, and note in
 *               started-with that it was started correctly
 *   silent      note its process id in pid, then say nothing for a minute
 * </pre>
 */
public final class FakeCodex {

    private static final String RATE_LIMITS = "{\"id\":2,\"result\":{\"rateLimits\":{"
            + "\"primary\":{\"usedPercent\":25,\"windowDurationMins\":300,\"resetsAt\":1796014800},"
            + "\"secondary\":{\"usedPercent\":40,\"windowDurationMins\":10080,\"resetsAt\":1796385600}}}}";

    private FakeCodex() {
    }

    public static void main(String[] args) throws Exception {
        Path notes = Path.of(args[0]);
        if (args[1].equals("silent")) {
            Files.writeString(notes.resolve("pid"), ProcessHandle.current().pid() + "\n");
            Thread.sleep(60_000);
            return;
        }
        Files.writeString(notes.resolve("started-with"), args[1] + " " + System.getenv("CODEX_HOME") + "\n");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            if (line.contains("\"initialize\"")) {
                System.out.print("{\"id\":1,\"result\":{\"userAgent\":\"fake\"}}\n");
            } else if (line.contains("account/rateLimits/read")) {
                System.out.print(RATE_LIMITS + "\n");
            }
            System.out.flush();
        }
    }
}
