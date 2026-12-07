package com.gleanerdispatch.runner.executors;

import static com.gleanerdispatch.runner.RunnerFixtures.git;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.runner.RunContext;
import com.gleanerdispatch.runner.RunJob;
import com.gleanerdispatch.runner.RunPaths;
import com.gleanerdispatch.runner.RunResult;
import com.gleanerdispatch.runner.RunStatus;
import com.gleanerdispatch.runner.RunnerFixtures;

/**
 * The part every CLI agent shares, with an agent made up for the test. What happens once an
 * agent runs is covered through the two real executors; these tests are about an agent that
 * never gets that far, and about the check of the settings.
 */
class CliAgentExecutorTest {

    private static final String BRANCH = "gleaner/my-task-1";

    private static final RunContext CONTEXT = new RunContext() {

        @Override
        public Process start(ProcessBuilder builder) throws IOException {
            return builder.start();
        }

        @Override
        public RunStatus stopReason() {
            return null;
        }
    };

    /** An agent whose preparation fails before any process is started, the way a full disk would make it. */
    private static final class UnpreparedAgent extends CliAgentExecutor {

        private final List<String> settings;

        UnpreparedAgent(List<String> settings) {
            super(RunnerFixtures.properties(List.of("claude"), List.of("gh"), List.of()), Map.of("PATH", System.getenv("PATH")));
            this.settings = settings;
            checkSettings();
        }

        @Override
        public ExecutorType type() {
            return ExecutorType.API;
        }

        @Override
        protected String agentName() {
            return "Test Agent";
        }

        @Override
        protected String settingsBlock() {
            return "gleaner.runner.test-agent";
        }

        @Override
        protected List<String> ownEnvPassthrough() {
            return List.of();
        }

        @Override
        protected String forbiddenArgument(List<String> arguments) {
            return arguments.contains("--unsafe") ? "--unsafe" : null;
        }

        @Override
        protected String forbiddenBecause() {
            return "it is unsafe";
        }

        @Override
        protected List<String> commandFromSettings(AgentMode mode) {
            refuseForbidden(settings);
            return settings;
        }

        @Override
        protected AgentSession openSession(String model, AgentMode mode) throws IOException {
            throw new IOException("No space left on device");
        }
    }

    private Path dir;
    private Path repo;
    private RunPaths paths;

    @BeforeEach
    void setUp() {
        dir = RunnerFixtures.tempDir("cli-agent-");
        repo = RunnerFixtures.newRepo(dir);
        Path data = dir.resolve("data");
        paths = new RunPaths(data.resolve("worktrees/run-1"), data.resolve("scratch/run-1"),
                data.resolve("transcripts/run-1.jsonl"), data.resolve("outbox/my-task-run-1.md"));
    }

    @Test
    void aCodeTaskWhoseAgentCouldNotBePreparedLeavesNoWorktreeAndNoBranch() throws Exception {
        RunJob job = new RunJob(1, "my-task", "Write billing tests", TaskKind.CODE, "prompt", repo.toString(), "main",
                Delivery.BRANCH, BRANCH, Duration.ofMinutes(5), "test-agent", ExecutorType.API, null, paths);

        RunResult result = new UnpreparedAgent(List.of()).execute(job, CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).isEqualTo("Could not prepare the Test Agent run: No space left on device");
        // The agent never ran, so nothing is kept "for inspection".
        assertThat(result.branch()).isNull();
        assertThat(paths.worktree()).doesNotExist();
        assertThat(git(repo, "branch", "--list", BRANCH)).isEmpty();
        assertThat(git(repo, "worktree", "list").lines()).hasSize(1);
        assertThat(Files.readString(paths.transcript())).contains("\"event\":\"finished\"");
    }

    @Test
    void aChatTaskWhoseAgentCouldNotBePreparedFailsWithAResult() throws Exception {
        RunJob job = new RunJob(1, "my-task", "Summarise the news", TaskKind.CHAT, "prompt", null, null, Delivery.FILE,
                null, Duration.ofMinutes(5), "test-agent", ExecutorType.API, null, paths);

        RunResult result = new UnpreparedAgent(List.of()).execute(job, CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).isEqualTo("Could not prepare the Test Agent run: No space left on device");
        assertThat(paths.scratch()).doesNotExist();
        assertThat(paths.outboxFile()).doesNotExist();
        // A result, not an exception: the transcript is closed off like that of any other run.
        assertThat(Files.readString(paths.transcript())).contains("\"event\":\"finished\"");
    }

    @Test
    void aSettingTheAgentsRuleRefusesStopsTheStart() {
        assertThatThrownBy(() -> new UnpreparedAgent(List.of("--fine", "--unsafe")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("gleaner.runner.test-agent must not use '--unsafe': it is unsafe.");
    }
}
