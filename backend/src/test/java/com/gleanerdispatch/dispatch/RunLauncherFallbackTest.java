package com.gleanerdispatch.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskSource;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;

/** The safety net that is used when the app has no real {@link RunLauncher} bean. */
class RunLauncherFallbackTest {

    @Test
    void theFallbackLauncherIsNeverBusyAndStartsNothing() {
        RunLauncher fallback = new RunLauncherFallbackConfiguration().notConnectedRunLauncher();
        Executor executor = new Executor("claude-code-local", "test-plan", ExecutorType.CLAUDE_CODE, "local",
                List.of("code"), null);
        Instant created = Instant.parse("2026-11-01T00:00:00Z");
        Task task = new Task("any", "Any task", Tier.BACKLOG, 100, TaskKind.CHAT, "prompt", null, Delivery.FILE,
                new Task.Estimate(5, 30), "chat-default", null, false, true, null, null, null, TaskSource.YAML, "any.yaml",
                TaskStatus.READY, null, created, created);

        assertThat(fallback.isPlanBusy("test-plan")).isFalse();
        assertThatThrownBy(() -> fallback.launch(task, executor))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(RunLauncherFallbackConfiguration.NOT_CONNECTED);
    }
}
