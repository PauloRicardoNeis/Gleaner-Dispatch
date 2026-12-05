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
 * @param gitBinary         {@code git} to search the PATH, or a full path
 * @param ghBinary          GitHub's CLI, used only to open draft pull requests
 * @param toolTimeout       limit for one git or gh command (a fetch, a push)
 */
@ConfigurationProperties("gleaner.runner")
public record RunnerProperties(
        @DefaultValue("2") int maxConcurrentRuns,
        @DefaultValue("PT5S") Duration killGrace,
        @DefaultValue("git") String gitBinary,
        @DefaultValue("gh") String ghBinary,
        @DefaultValue("PT5M") Duration toolTimeout,
        @DefaultValue ClaudeCode claudeCode) {

    /**
     * How Claude Code is started. One command line is built from these, see
     * {@link com.gleanerdispatch.runner.executors.ClaudeCodeExecutor#command}.
     *
     * @param binary             {@code claude} to search the PATH, or a full path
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
            @DefaultValue("claude") String binary,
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
                    "APPDATA", "LOCALAPPDATA", "SYSTEMROOT", "PATHEXT", "TEMP", "TMP" }) List<String> envPassthrough) {

        public ClaudeCode {
            allowedTools = copy(allowedTools);
            chatTools = copy(chatTools);
            chatAllowedTools = copy(chatAllowedTools);
            extraArgs = copy(extraArgs);
            envPassthrough = copy(envPassthrough);
        }

        private static List<String> copy(List<String> list) {
            return list == null ? List.of() : List.copyOf(list);
        }
    }
}
