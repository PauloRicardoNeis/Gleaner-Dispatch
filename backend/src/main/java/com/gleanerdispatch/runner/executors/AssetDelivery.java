package com.gleanerdispatch.runner.executors;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Set;

/**
 * Copies the files of an asset run to their folder in the outbox. The folder appears whole or not
 * at all: the files are copied to a folder next to it first, which is then renamed in one step.
 * Until {@link #deliver} has returned, nothing may be assumed to have arrived.
 */
final class AssetDelivery {

    private AssetDelivery() {
    }

    /**
     * @param found  what to deliver; every file is copied, with its sub-folders
     * @param target the outbox folder to create; it must not exist yet
     * @throws IOException when a file cannot be copied or the folder cannot be made. Nothing is
     *                     left in the outbox then, and the message names the file.
     */
    static void deliver(AssetFiles found, Path target) throws IOException {
        Path outbox = target.getParent();
        Files.createDirectories(outbox);
        Path staging = Files.createTempDirectory(outbox, ".incoming-");
        try {
            for (Path file : found.files()) {
                try {
                    // The relative path is kept as a path, not as text: a name need not survive being read as text again.
                    Path copy = staging.resolve(found.folder().relativize(file));
                    Files.createDirectories(copy.getParent());
                    copyBytes(file, copy);
                } catch (IOException | InvalidPathException e) {
                    throw new IOException("'%s' could not be copied (%s%s).".formatted(found.name(file),
                            e.getClass().getSimpleName(), e.getMessage() == null ? "" : ": " + e.getMessage()), e);
                }
            }
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            FileTrees.delete(staging);
            throw e;
        }
    }

    /**
     * Copies what is in the file, and only if the file itself is there: should a link have taken
     * its place since the folder was looked at, the link itself is opened, not what it points at
     * (on Linux and macOS that open fails). The folders above the file are not pinned this way;
     * what keeps those still is that the agent's processes were stopped before the folder was read.
     */
    private static void copyBytes(Path file, Path copy) throws IOException {
        try (FileChannel in = FileChannel.open(file, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
                FileChannel out = FileChannel.open(copy, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            long size = in.size();
            long position = 0;
            while (position < size) {
                long moved = out.transferFrom(in, position, size - position);
                if (moved <= 0) {
                    break; // the file shrank while it was read
                }
                position += moved;
            }
        }
    }
}
