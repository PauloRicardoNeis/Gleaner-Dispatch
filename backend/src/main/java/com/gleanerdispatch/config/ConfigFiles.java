package com.gleanerdispatch.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Writes files of the config folder so that a reader never sees half a file. The text goes to a
 * temporary file in the same folder first, which is then moved over the real name in one step.
 * A sync that runs at the same moment, or a crash halfway, sees either the old file or the new
 * one.
 *
 * <p>The temporary file ends in {@code .tmp}, so a sync never takes it for a task file.
 */
public final class ConfigFiles {

    private ConfigFiles() {
    }

    /** Replaces the text of an existing file (or writes it if it is not there). */
    public static void replace(Path file, String text) throws IOException {
        Path temp = writeTemp(file, text);
        try {
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                // Some file systems cannot rename in one step; a plain replace is the next best thing.
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Writes a new file.
     *
     * @throws java.nio.file.FileAlreadyExistsException when a file of that name is already there;
     *                                                  it is left as it was
     */
    public static void createNew(Path file, String text) throws IOException {
        Path temp = writeTemp(file, text);
        try {
            // Without REPLACE_EXISTING the move fails if the name is taken, so nothing is overwritten.
            Files.move(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static Path writeTemp(Path file, String text) throws IOException {
        Path folder = file.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        Path temp = Files.createTempFile(folder, "." + file.getFileName() + "-", ".tmp");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
        return temp;
    }
}
