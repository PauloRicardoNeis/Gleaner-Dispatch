package com.gleanerdispatch.runner.collectors;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.gleanerdispatch.runner.Programs;
import com.gleanerdispatch.usage.SampleSource;

/**
 * Codex's best source: ask the installed {@code codex} CLI itself, through
 * {@link CodexAppServerClient}. Codex uses its own sign-in, so no token passes through this app.
 */
public class CodexAppServerSource implements UsageSource {

    private final String binary;
    private final List<String> arguments;
    private final Path codexHome;
    private final Duration timeout;

    /**
     * @param binary    {@code codex} to search the PATH, or a full path to the program
     * @param arguments what to put after the binary, normally just {@code app-server}
     * @param codexHome Codex's folder, passed on as {@code CODEX_HOME}
     */
    public CodexAppServerSource(String binary, List<String> arguments, Path codexHome, Duration timeout) {
        this.binary = binary;
        this.arguments = List.copyOf(arguments);
        this.codexHome = codexHome;
        this.timeout = timeout;
    }

    @Override
    public String name() {
        return "app-server";
    }

    @Override
    public SampleSource sampleSource() {
        return SampleSource.CLI;
    }

    @Override
    public boolean available() {
        return Programs.find(binary, System.getenv("PATH")).isPresent();
    }

    @Override
    public List<WindowReading> read() throws Exception {
        Path program = Programs.find(binary, System.getenv("PATH"))
                .orElseThrow(() -> new SourceException("codex binary '" + binary + "' not found."));
        List<String> command = new ArrayList<>();
        command.add(program.toString());
        command.addAll(arguments);
        List<WindowReading> readings = CodexRateLimitsParser.fromAppServer(
                new CodexAppServerClient(command, codexHome, timeout).readRateLimits());
        if (readings.isEmpty()) {
            throw new SourceException("codex app-server returned no rate-limit windows."
                    + " Is Codex signed in with a ChatGPT plan (not an API key)?");
        }
        return readings;
    }
}
