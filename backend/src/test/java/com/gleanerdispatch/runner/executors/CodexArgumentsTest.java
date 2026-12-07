package com.gleanerdispatch.runner.executors;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** Which Codex arguments the settings may contain. Each case is one way to reach past the sandbox. */
class CodexArgumentsTest {

    @Test
    void flagsThatSetWidenOrSwitchOffTheSandboxAreRefused() {
        assertThat(forbidden("--sandbox", "danger-full-access")).isEqualTo("--sandbox");
        assertThat(forbidden("--sandbox=read-only")).isEqualTo("--sandbox=read-only");
        assertThat(forbidden("-s", "workspace-write")).isEqualTo("-s");
        assertThat(forbidden("-sdanger-full-access")).isEqualTo("-sdanger-full-access");
        assertThat(forbidden("--dangerously-bypass-approvals-and-sandbox")).isNotNull();
        assertThat(forbidden("--dangerously-bypass-hook-trust")).isNotNull();
        assertThat(forbidden("--yolo")).isNotNull();
        assertThat(forbidden("--full-auto")).isNotNull();
        assertThat(forbidden("--add-dir", "/anywhere")).isEqualTo("--add-dir");
        assertThat(forbidden("--add-dir=/anywhere")).isNotNull();
        assertThat(forbidden("--trust")).isNotNull();
    }

    @Test
    void flagsThatChangeTheApprovalsAreRefused() {
        assertThat(forbidden("--approve-for-me")).isNotNull();
        assertThat(forbidden("--ask-for-approval", "on-request")).isNotNull();
        assertThat(forbidden("-a", "on-request")).isNotNull();
    }

    @Test
    void flagsThatMoveTheAgentToAnotherFolderAreRefused() {
        assertThat(forbidden("-C", "/home/owner/code/my-app")).isEqualTo("-C");
        assertThat(forbidden("-C/home/owner/code/my-app")).isNotNull();
        assertThat(forbidden("--cd", "/home/owner/code/my-app")).isNotNull();
        assertThat(forbidden("--cd=/home/owner/code/my-app")).isNotNull();
        assertThat(forbidden("--worktree")).isNotNull();
    }

    @Test
    void aRefusedFlagCutShortIsRefusedToo() {
        assertThat(forbidden("--sand", "danger-full-access")).isEqualTo("--sand");
        assertThat(forbidden("--add", "/anywhere")).isNotNull();
        assertThat(forbidden("--c", "/somewhere")).isNotNull();
    }

    @Test
    void configurationOverridesAreRefusedByTheirKeyWhateverTheValue() {
        assertThat(forbidden("-c", "sandbox_mode=\"danger-full-access\"")).isEqualTo("-c sandbox_mode=\"danger-full-access\"");
        // A TOML escape spells the same value without the words a search would look for.
        assertThat(forbidden("-c", "sandbox_mode=\"danger\\u002dfull\\u002daccess\"")).isNotNull();
        assertThat(forbidden("-c", "sandbox_mode=read-only")).isNotNull();
        assertThat(forbidden("-c", "sandbox_workspace_write.writable_roots=[\"/\"]")).isNotNull();
        assertThat(forbidden("-c", "sandbox_workspace_write.network_access=true")).isNotNull();
        assertThat(forbidden("-c", "sandbox_permissions=[\"disk-full-read-access\"]")).isNotNull();
        assertThat(forbidden("-c", "approval_policy=on-request")).isNotNull();
        assertThat(forbidden("-c", "approvals_reviewer=auto")).isNotNull();
        assertThat(forbidden("-c", "default_permissions=wide")).isNotNull();
        assertThat(forbidden("-c", "permissions.wide.filesystem=\"all\"")).isNotNull();
        // Inside a profile, in quotes, with spaces, in capitals.
        assertThat(forbidden("-c", "profiles.night.sandbox_mode=x")).isNotNull();
        assertThat(forbidden("-c", "\"sandbox_mode\"=x")).isNotNull();
        assertThat(forbidden("-c", " sandbox_mode = x")).isNotNull();
        assertThat(forbidden("-c", "SANDBOX_MODE=x")).isNotNull();
    }

    @Test
    void everySpellingOfAConfigurationOverrideIsRead() {
        assertThat(forbidden("-c=sandbox_mode=x")).isEqualTo("-c=sandbox_mode=x");
        assertThat(forbidden("-csandbox_mode=x")).isEqualTo("-csandbox_mode=x");
        assertThat(forbidden("--config", "sandbox_mode=x")).isEqualTo("--config sandbox_mode=x");
        assertThat(forbidden("--config=sandbox_mode=x")).isEqualTo("--config=sandbox_mode=x");
        assertThat(forbidden("--conf", "approval_policy=on-request")).isNotNull();
    }

    @Test
    void theFirstRefusedArgumentIsFoundAmongAllowedOnes() {
        assertThat(forbidden("--ephemeral", "-c", "model_reasoning_effort=high", "--add-dir", "/anywhere"))
                .isEqualTo("--add-dir");
    }

    @Test
    void whatDoesNotTouchTheSandboxIsAllowed() {
        assertThat(forbidden()).isNull();
        assertThat(forbidden("--ephemeral", "--ignore-user-config", "--ignore-rules", "--skip-git-repo-check")).isNull();
        assertThat(forbidden("-c", "model_reasoning_effort=high", "--config=model_verbosity=low")).isNull();
        assertThat(forbidden("-m", "gpt-test", "--model", "gpt-test", "--color", "never", "--profile", "night")).isNull();
        // A value is not a key: mentioning the sandbox in a value is no reason to refuse.
        assertThat(forbidden("-c", "developer_instructions=\"stay in the sandbox\"")).isNull();
        // The first word of a command that starts Codex through node, and a lone dash.
        assertThat(forbidden("C:/npm/node_modules/@openai/codex/bin/codex.js", "-")).isNull();
    }

    private static String forbidden(String... arguments) {
        return CodexArguments.firstForbidden(List.of(arguments));
    }
}
