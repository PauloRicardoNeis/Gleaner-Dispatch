package com.gleanerdispatch.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DataDirectoryLockTest {

    /** Another process's part: takes the lock, says so, and holds it until it is told to end. */
    public static void main(String[] args) throws Exception {
        DataDirectoryLock.acquire(Path.of(args[0]));
        System.out.println("held");
        System.in.read();
    }

    private static Process otherProcessHolding(Path dataDir) throws Exception {
        Process other = new ProcessBuilder(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                DataDirectoryLockTest.class.getName(), dataDir.toString()))
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        BufferedReader said = new BufferedReader(new InputStreamReader(other.getInputStream(), StandardCharsets.UTF_8));
        assertThat(said.readLine()).isEqualTo("held");
        return other;
    }

    @Test
    void aSecondProcessOnTheSameDataFolderIsRefusedUntilTheFirstEnds(@TempDir Path folder) throws Exception {
        Path dataDir = Files.createDirectories(folder.resolve("Dados do João").resolve("data"));
        Process other = otherProcessHolding(dataDir);
        try {
            assertThatThrownBy(() -> DataDirectoryLock.acquire(dataDir))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Another Gleaner Dispatch already uses the data folder")
                    .hasMessageContaining(dataDir.toString())
                    .hasMessageContaining("GLEANER_HOME");
        } finally {
            // Killed, not asked to end: the system gives the lock back however the process ends.
            other.destroyForcibly();
            assertThat(other.waitFor(30, TimeUnit.SECONDS)).isTrue();
        }

        // Windows may take a moment after a process has ended to close the files it had open.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (true) {
            try {
                DataDirectoryLock.acquire(dataDir);
                break;
            } catch (IllegalStateException stillHeld) {
                assertThat(System.nanoTime()).as("the lock of a process that has ended is given back").isLessThan(deadline);
                Thread.sleep(100);
            }
        }
        assertThat(dataDir.resolve(DataDirectoryLock.FILE)).exists();
    }

    @Test
    void oneProcessTakesTheLockOnceHoweverOftenItAsks(@TempDir Path folder) throws Exception {
        DataDirectoryLock.acquire(folder);
        assertThatCode(() -> DataDirectoryLock.acquire(folder)).doesNotThrowAnyException();
        // The same folder, spelled another way.
        assertThatCode(() -> DataDirectoryLock.acquire(folder.resolve("x").resolve(".."))).doesNotThrowAnyException();

        // And it really is held: another process cannot take it.
        Process other = new ProcessBuilder(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                DataDirectoryLockTest.class.getName(), folder.toString()))
                .redirectErrorStream(true)
                .start();
        String said = new String(other.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(other.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(other.exitValue()).isNotZero();
        assertThat(said).contains("Another Gleaner Dispatch already uses the data folder").doesNotContain("held");
    }
}
