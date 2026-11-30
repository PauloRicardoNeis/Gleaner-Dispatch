package com.gleanerdispatch.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

@DisabledOnOs(OS.WINDOWS)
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
        Process process = new ProcessBuilder("sh", "-c",
                "i=0; while [ $i -lt 300 ]; do sleep 100000 & echo $! >> pids; i=$((i+1)); done; wait")
                .directory(dir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
        await().atMost(PATIENCE).until(() -> Files.exists(pids) && Files.readAllLines(pids).size() >= 20);

        ProcessTree.kill(process, Duration.ofSeconds(5));

        assertThat(process.waitFor(PATIENCE.toSeconds(), java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        List<Long> children = Files.readAllLines(pids).stream().filter(l -> !l.isBlank()).map(Long::parseLong).toList();
        assertThat(children).hasSizeGreaterThanOrEqualTo(20);
        await().atMost(PATIENCE).untilAsserted(() ->
                assertThat(children.stream().filter(RunnerFixtures::isRunning).toList()).isEmpty());
    }
}
