package com.gleanerdispatch.runner.executors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.runner.RunnerProperties;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs a task with the Claude Code CLI in headless mode ({@code claude -p}), signed in with
 * the owner's subscription. The flow of a run (worktree, commit, delivery, outbox) is in
 * {@link CliAgentExecutor}; this class holds what is particular to Claude Code: its command
 * line and how to read the result it prints.
 *
 * <p>A code task runs with an allowlist of tools and a turn limit; a chat task with read-only
 * tools. The flag that switches all permission checks off is refused even if someone
 * configures it.
 */
@Component
public class ClaudeCodeExecutor extends CliAgentExecutor {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<String> OUTPUT_FORMATS = List.of("stream-json", "json");
    /** Arguments and values that switch permission checks off. Never passed, whatever the settings say. */
    private static final List<String> FORBIDDEN = List.of("--dangerously-skip-permissions",
            "--allow-dangerously-skip-permissions", "bypasspermissions");

    private final RunnerProperties.ClaudeCode claude;

    @Autowired
    public ClaudeCodeExecutor(RunnerProperties properties) {
        this(properties, System.getenv());
    }

    /** For tests: {@code daemonEnvironment} stands in for the daemon's own environment variables. */
    ClaudeCodeExecutor(RunnerProperties properties, Map<String, String> daemonEnvironment) {
        super(properties, daemonEnvironment);
        this.claude = properties.claudeCode();
        if (!OUTPUT_FORMATS.contains(claude.outputFormat())) {
            throw new IllegalStateException("gleaner.runner.claude-code.output-format must be one of "
                    + OUTPUT_FORMATS + ", got '" + claude.outputFormat() + "'");
        }
        checkSettings();
    }

    @Override
    public ExecutorType type() {
        return ExecutorType.CLAUDE_CODE;
    }

    @Override
    protected String agentName() {
        return "Claude Code";
    }

    @Override
    protected String settingsBlock() {
        return "gleaner.runner.claude-code";
    }

    @Override
    protected List<String> ownEnvPassthrough() {
        return claude.envPassthrough();
    }

    @Override
    protected List<String> commandFromSettings(AgentMode mode) {
        return command(null, mode);
    }

    /** Anywhere on the command line, also inside a value such as {@code --permission-mode=bypassPermissions}. */
    @Override
    protected String forbiddenArgument(List<String> arguments) {
        return arguments.stream()
                .filter(argument -> FORBIDDEN.stream().anyMatch(argument.toLowerCase(Locale.ROOT)::contains))
                .findFirst().orElse(null);
    }

    @Override
    protected String forbiddenBecause() {
        return "agents never run with permission checks switched off";
    }

    @Override
    protected AgentSession openSession(String model, AgentMode mode) {
        return new Session(command(model, mode));
    }

    /**
     * The exact command line, without the prompt (which goes to standard input). With the
     * default settings a code task runs:
     *
     * <pre>
     * claude -p --output-format stream-json --verbose --permission-mode acceptEdits
     *   --allowedTools "Read,Edit,Write,Glob,Grep,Bash(git status *),Bash(git diff *),Bash(git log *),Bash(git add *),Bash(git commit *)"
     *   --max-turns 40 [--model &lt;model&gt;] [extra args]
     * </pre>
     *
     * and a chat task:
     *
     * <pre>
     * claude -p --output-format stream-json --verbose --permission-mode dontAsk
     *   --tools "Read,Glob,Grep,WebSearch,WebFetch" --allowedTools "WebSearch,WebFetch"
     *   --max-turns 40 [--model &lt;model&gt;] [extra args]
     * </pre>
     *
     * @param model the executor's model, or null for Claude Code's default
     * and an asset task like a chat task, but with {@code --permission-mode dontAsk}, the tools
     * {@code Read,Write,Edit,Glob,Grep,WebSearch,WebFetch} and {@code --allowedTools
     * "Edit(./**),WebSearch,WebFetch"}: it may create and change files only in its own folder.
     *
     * @param mode what the run is for
     */
    public List<String> command(String model, AgentMode mode) {
        List<String> command = new ArrayList<>(claude.command());
        command.addAll(List.of("-p", "--output-format", claude.outputFormat()));
        if (claude.outputFormat().equals("stream-json")) {
            command.add("--verbose"); // Claude Code requires it for stream-json in print mode
        }
        String permissionMode = switch (mode) {
            case CODE -> claude.permissionMode();
            case CHAT -> claude.chatPermissionMode();
            case ASSET -> claude.assetPermissionMode();
        };
        command.addAll(List.of("--permission-mode", permissionMode));
        List<String> tools = switch (mode) {
            case CODE -> List.of();
            case CHAT -> claude.chatTools();
            case ASSET -> claude.assetTools();
        };
        if (!tools.isEmpty()) {
            command.addAll(List.of("--tools", String.join(",", tools)));
        }
        List<String> allowed = switch (mode) {
            case CODE -> claude.allowedTools();
            case CHAT -> claude.chatAllowedTools();
            case ASSET -> claude.assetAllowedTools();
        };
        if (!allowed.isEmpty()) {
            command.addAll(List.of("--allowedTools", String.join(",", allowed)));
        }
        if (claude.maxTurns() > 0) {
            command.addAll(List.of("--max-turns", String.valueOf(claude.maxTurns())));
        }
        if (model != null && !model.isBlank()) {
            command.addAll(List.of("--model", model));
        }
        command.addAll(claude.extraArgs());
        refuseForbidden(command); // all of it: the permission modes are settings too
        return command;
    }

    /**
     * One {@code claude -p} process. Claude Code ends its output with one
     * {@code {"type":"result",...}} object, which says everything about how the run went.
     */
    private final class Session implements AgentSession {

        private final List<String> command;
        private final AtomicReference<JsonNode> result = new AtomicReference<>();

        Session(List<String> command) {
            this.command = command;
        }

        @Override
        public List<String> command() {
            return command;
        }

        @Override
        public void onOutput(String line) {
            if (!line.startsWith("{") || !line.contains("\"result\"")) {
                return;
            }
            try {
                JsonNode node = MAPPER.readTree(line);
                if ("result".equals(node.path("type").asString(""))) {
                    result.set(node);
                }
            } catch (JacksonException e) {
                // not the result line
            }
        }

        @Override
        public AgentOutcome outcome(int exitCode, String lastErrors) {
            JsonNode node = result.get();
            if (node == null) {
                String detail = lastErrors.isBlank() ? "it printed no result" : AgentOutcome.shorten(lastErrors);
                return AgentOutcome.failed(exitCode, exitCode == 0
                        ? "Claude Code ended without a result (" + detail + ")."
                        : "Claude Code exited with code %d: %s.".formatted(exitCode, detail));
            }
            String answer = node.path("result").asString("");
            if (exitCode != 0 || node.path("is_error").asBoolean(false)) {
                String subtype = node.path("subtype").asString("");
                String detail = answer.isBlank() ? subtype : AgentOutcome.shorten(answer);
                if (subtype.contains("max_turns")) {
                    detail = "it reached the limit of %d turns (gleaner.runner.claude-code.max-turns)".formatted(claude.maxTurns());
                }
                return AgentOutcome.failed(exitCode, exitCode == 0
                        ? "Claude Code reported an error: %s.".formatted(detail)
                        : "Claude Code exited with code %d: %s.".formatted(exitCode, detail));
            }
            int turns = node.path("num_turns").asInt(0);
            // Tool calls the permission rules refused; worth knowing when tuning the allowed-tools list.
            int denials = node.path("permission_denials").size();
            return AgentOutcome.finished(exitCode, answer,
                    turns > 0 ? " in " + turns + " turn(s)" : "",
                    denials > 0 ? " %d tool call(s) were refused by the permission rules (see the transcript).".formatted(denials) : "");
        }

        @Override
        public void close() {
            // nothing was set aside
        }
    }
}
