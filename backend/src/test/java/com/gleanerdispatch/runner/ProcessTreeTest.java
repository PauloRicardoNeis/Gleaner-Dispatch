package com.gleanerdispatch.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.runner.fake.JavaProgram;
import com.gleanerdispatch.runner.fake.Spawner;

class ProcessTreeTest {

    private static final Duration PATIENCE = Duration.ofSeconds(90);

    /**
     * The hard case: the process is killed while it is busy starting children. None of them
     * may survive, including the ones started in the instant the kill happens.
     */
    @Test
    void killsAProcessThatIsStillStartingChildren() throws Exception {
        Path dir = RunnerFixtures.tempDir("process-tree-");
        Path pids = dir.resolve("pids");
        Process process = new ProcessBuilder(JavaProgram.command(Spawner.class, pids.toString()))
                .directory(dir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
        Instant spawnerStarted = process.toHandle().info().startInstant().orElseThrow();
        await().atMost(PATIENCE).until(() -> Files.exists(pids) && Files.readAllLines(pids).size() >= 20);

        ProcessTree.kill(process, Duration.ofSeconds(5));

        assertThat(process.waitFor(PATIENCE.toSeconds(), java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        List<Long> children = Files.readAllLines(pids).stream().filter(l -> !l.isBlank()).map(Long::parseLong).toList();
        assertThat(children).hasSizeGreaterThanOrEqualTo(20);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(
                children.stream().filter(pid -> stillRunsAsSpawnersChild(pid, spawnerStarted)).toList()).isEmpty());
    }

    /**
     * Whether the child with this id is still running. Once a child is dead its id may be given to an
     * unrelated process, so only a process running the Spawner's program, started after the Spawner, counts.
     * When the system will not tell, the process counts as a survivor.
     */
    private static boolean stillRunsAsSpawnersChild(long pid, Instant spawnerStarted) {
        if (!RunnerFixtures.isRunning(pid)) {
            return false;
        }
        return ProcessHandle.of(pid).map(ProcessHandle::info)
                .filter(info -> info.startInstant().map(started -> !started.isBefore(spawnerStarted)).orElse(true))
                .filter(info -> info.command().map(Spawner::isHangProgram).orElse(true))
                .isPresent();
    }
}
