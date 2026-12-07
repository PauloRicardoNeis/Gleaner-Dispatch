package com.gleanerdispatch.store;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;

/**
 * Makes sure only one backend uses a data folder: two would both dispatch tasks and write the
 * same database.
 *
 * <p>The backend that starts takes the system's file lock on {@code backend.lock} in the data
 * folder and keeps it for as long as its process lives. A second backend pointed at the same
 * folder, whoever started it and on whatever port, cannot take the lock and refuses to start.
 * The system gives the lock back when the process ends, however it ends, so there is never a
 * stale lock to clean up, and the file itself can stay.
 *
 * <p>The lock is between processes. Inside one process it is taken once per folder (tests start
 * several application contexts on the same folder in one process).
 */
public final class DataDirectoryLock {

    /** The lock file's name in the data folder. */
    public static final String FILE = "backend.lock";

    /** The locks this process holds, by lock file. The channels stay open until the process ends. */
    private static final Map<Path, FileChannel> HELD = new HashMap<>();

    private DataDirectoryLock() {
    }

    /**
     * Takes the lock on {@code dataDir} for this process, or throws when another process has it.
     *
     * @throws IllegalStateException when another process holds the lock; the message is for the owner
     */
    public static synchronized void acquire(Path dataDir) {
        Path folder = dataDir.toAbsolutePath().normalize();
        Path file = folder.resolve(FILE);
        if (HELD.containsKey(file)) {
            return;
        }
        FileChannel channel = null;
        FileLock lock;
        try {
            channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            lock = channel.tryLock();
        } catch (IOException e) {
            // A folder where files cannot be locked at all (some network shares). Refusing to start
            // there would help nobody, so the backend runs without the guard and says so.
            closeQuietly(channel);
            System.err.println("Could not lock " + file + " (" + e
                    + "); nothing stops a second Gleaner Dispatch from using this data folder.");
            return;
        }
        if (lock == null) {
            closeQuietly(channel);
            throw new IllegalStateException(("Another Gleaner Dispatch already uses the data folder %s (it holds the lock on %s)."
                    + " Two of them would both dispatch tasks and write the same database, so this one does not start."
                    + " Stop the other one first, or give this one a folder of its own with GLEANER_HOME or GLEANER_DATA_DIR.")
                    .formatted(folder, file));
        }
        HELD.put(file, channel);
    }

    private static void closeQuietly(FileChannel channel) {
        if (channel != null) {
            try {
                channel.close();
            } catch (IOException e) {
                // nothing was locked through it
            }
        }
    }
}
