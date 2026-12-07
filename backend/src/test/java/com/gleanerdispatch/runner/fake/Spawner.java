package com.gleanerdispatch.runner.fake;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Locale;

/**
 * Keeps starting children that hang, and notes each one's process id in the file it is given:
 * a process that is busy starting things at the moment it is killed.
 */
public final class Spawner {

    /** A small system program that does nothing for a long time. */
    private static final List<String> HANG = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")
            ? List.of("ping", "-n", "100000", "127.0.0.1")
            : List.of("sleep", "100000");

    private Spawner() {
    }

    /** Whether a process running this program (a full path, as {@link ProcessHandle.Info#command()} gives it) is one of the hanging children. */
    public static boolean isHangProgram(String command) {
        String name = Path.of(command).getFileName().toString().toLowerCase(Locale.ROOT);
        return name.equals(HANG.get(0)) || name.equals(HANG.get(0) + ".exe");
    }

    public static void main(String[] args) throws Exception {
        Path pids = Path.of(args[0]);
        for (int i = 0; i < 300; i++) {
            Process child = new ProcessBuilder(HANG).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            Files.writeString(pids, child.pid() + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        Thread.sleep(Long.MAX_VALUE);
    }
}
