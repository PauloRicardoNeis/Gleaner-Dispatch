package com.gleanerdispatch.runner.collectors;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;

import com.gleanerdispatch.runner.Programs;
import com.gleanerdispatch.usage.SampleSource;

/**
 * Claude's best source: ask the installed {@code claude} CLI itself, through
 * {@link ClaudeControlClient}. Claude Code uses and renews its own sign-in, so no token passes
 * through this app and readings do not stop when the saved token expires.
 */
public class ClaudeCliUsageSource implements UsageSource {

    private final String binary;
    private final List<String> arguments;
    private final Duration timeout;

    /**
     * @param binary    {@code claude} to search the PATH, or a full path to the program
     * @param arguments what to put after the binary: print mode, stream-json both ways, no customizations
     */
    public ClaudeCliUsageSource(String binary, List<String> arguments, Duration timeout) {
        this.binary = binary;
        this.arguments = List.copyOf(arguments);
        this.timeout = timeout;
    }

    @Override
    public String name() {
        return "cli-usage";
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
        List<String> command = new ArrayList<>();
        command.add(binary);
        command.addAll(arguments);
        JsonNode usage = new ClaudeControlClient(Programs.launchable(command, System.getenv("PATH")), timeout).readUsage();
        if (!usage.path("rate_limits_available").asBoolean(false)) {
            throw new SourceException("claude reported no plan rate limits."
                    + " Is Claude Code signed in with a Claude plan (not an API key)?");
        }
        return ClaudeUsageParser.parse(usage.path("rate_limits"));
    }
}
