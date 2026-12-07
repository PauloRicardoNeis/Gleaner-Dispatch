package com.gleanerdispatch.runner;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code gleaner.runner} block of application.yaml. The defaults below are the same as in
 * application.yaml, which also explains each one; docs/runner.md has the reasoning.
 *
 * @param maxConcurrentRuns how many jobs may run at the same time; more wait as {@code queued}
 * @param killGrace         after asking a process to stop, wait this long before killing it outright
 * @param gitCommand        how git is started: {@code git} to search the PATH, or a full path. A list adds fixed
 *                          first arguments, see {@link Programs}
 * @param ghCommand         how GitHub's CLI is started; used only to open draft pull requests
 * @param toolTimeout       limit for one git or gh command (a fetch, a push)
 * @param claudeCode        how the Claude Code executor starts its agent
 * @param codex             how the Codex executor starts its agent
 */
@ConfigurationProperties("gleaner.runner")
public record RunnerProperties(
        @DefaultValue("2") int maxConcurrentRuns,
        @DefaultValue("PT5S") Duration killGrace,
        @DefaultValue("git") List<String> gitCommand,
        @DefaultValue("gh") List<String> ghCommand,
        @DefaultValue("PT5M") Duration toolTimeout,
        @DefaultValue ClaudeCode claudeCode,
        @DefaultValue Codex codex) {

    public RunnerProperties {
        gitCommand = command("git-command", gitCommand);
        ghCommand = command("gh-command", ghCommand);
    }

    private static List<String> command(String setting, List<String> command) {
        if (command == null || command.isEmpty() || command.get(0).isBlank()) {
            throw new IllegalStateException("gleaner.runner." + setting + " must name a program.");
        }
        return List.copyOf(command);
    }

    private static List<String> copy(List<String> list) {
        return list == null ? List.of() : List.copyOf(list);
    }

    /**
     * How Claude Code is started. One command line is built from these, see
     * {@link com.gleanerdispatch.runner.executors.ClaudeCodeExecutor#command}.
     *
     * @param command            how Claude Code is started: {@code claude} to search the PATH, or a full path. A
     *                           list adds fixed first arguments, such as {@code [node, C:/path/to/cli.js]}
     * @param outputFormat       {@code stream-json} (every step, one JSON object per line) or {@code json} (only the result)
     * @param maxTurns           the agent stops after this many turns; 0 passes no limit
     * @param permissionMode     code tasks: {@code --permission-mode}; {@code acceptEdits} lets it edit files in its worktree
     * @param allowedTools       code tasks: {@code --allowedTools}, the tools and commands that run without asking
     * @param chatPermissionMode chat tasks: {@code --permission-mode}; {@code dontAsk} refuses everything not allowed
     * @param chatTools          chat tasks: {@code --tools}, the only built-in tools that exist for the agent
     * @param chatAllowedTools   chat tasks: {@code --allowedTools}
     * @param extraArgs          added at the end of the command line as they are
     * @param envPassthrough     the only environment variables the agent's process receives
     */
    public record ClaudeCode(
            @DefaultValue("claude") List<String> command,
            @DefaultValue("stream-json") String outputFormat,
            @DefaultValue("40") int maxTurns,
            @DefaultValue("acceptEdits") String permissionMode,
            @DefaultValue({ "Read", "Edit", "Write", "Glob", "Grep", "Bash(git status *)", "Bash(git diff *)",
                    "Bash(git log *)", "Bash(git add *)", "Bash(git commit *)" }) List<String> allowedTools,
            @DefaultValue("dontAsk") String chatPermissionMode,
            @DefaultValue({ "Read", "Glob", "Grep", "WebSearch", "WebFetch" }) List<String> chatTools,
            @DefaultValue({ "WebSearch", "WebFetch" }) List<String> chatAllowedTools,
            List<String> extraArgs,
            @DefaultValue({ "PATH", "HOME", "USER", "LOGNAME", "SHELL", "LANG", "LC_ALL", "LC_CTYPE", "TZ", "TERM",
                    "TMPDIR", "CLAUDE_CONFIG_DIR", "XDG_CONFIG_HOME", "XDG_DATA_HOME", "XDG_STATE_HOME",
                    "XDG_CACHE_HOME", "HTTPS_PROXY", "HTTP_PROXY", "NO_PROXY", "NODE_EXTRA_CA_CERTS", "USERPROFILE",
                    "HOMEDRIVE", "HOMEPATH", "APPDATA", "LOCALAPPDATA", "PROGRAMDATA", "PROGRAMFILES", "SYSTEMROOT",
                    "WINDIR", "COMSPEC", "PATHEXT", "TEMP", "TMP", "CLAUDE_CODE_GIT_BASH_PATH" }) List<String> envPassthrough) {

        public ClaudeCode {
            command = RunnerProperties.command("claude-code.command", command);
            allowedTools = copy(allowedTools);
            chatTools = copy(chatTools);
            chatAllowedTools = copy(chatAllowedTools);
            extraArgs = copy(extraArgs);
            envPassthrough = copy(envPassthrough);
        }
    }

    /**
     * How the Codex CLI is started. One command line is built from these, see
     * {@link com.gleanerdispatch.runner.executors.CodexExecutor#command}. The sandbox is not a
     * setting: a code task always gets {@code workspace-write} and a chat task {@code read-only}.
     *
     * @param command        how Codex is started: {@code codex} to search the PATH, or a full path. A list adds
     *                       fixed first arguments, such as {@code [node, C:/path/to/codex.js]}
     * @param extraArgs      added at the end of the command line as they are
     * @param envPassthrough the only environment variables the agent's process receives
     */
    public record Codex(
            @DefaultValue("codex") List<String> command,
            List<String> extraArgs,
            @DefaultValue({ "PATH", "HOME", "USER", "LOGNAME", "SHELL", "LANG", "LC_ALL", "LC_CTYPE", "TZ", "TERM",
                    "TMPDIR", "CODEX_HOME", "XDG_CONFIG_HOME", "XDG_DATA_HOME", "XDG_STATE_HOME", "XDG_CACHE_HOME",
                    "HTTPS_PROXY", "HTTP_PROXY", "NO_PROXY", "NODE_EXTRA_CA_CERTS", "USERPROFILE", "HOMEDRIVE",
                    "HOMEPATH", "USERNAME", "APPDATA", "LOCALAPPDATA", "PROGRAMDATA", "PROGRAMFILES", "SYSTEMROOT",
                    "WINDIR", "COMSPEC", "PATHEXT", "TEMP", "TMP" }) List<String> envPassthrough) {

        public Codex {
            command = RunnerProperties.command("codex.command", command);
            extraArgs = copy(extraArgs);
            envPassthrough = copy(envPassthrough);
        }
    }
}
