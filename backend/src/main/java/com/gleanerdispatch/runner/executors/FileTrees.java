package com.gleanerdispatch.runner.executors;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Work on a folder an agent wrote in, which may hold links to anywhere on this computer. Nothing
 * here ever goes through a link: a link is an entry of the folder it sits in, never a way into
 * the folder it points at.
 *
 * <p>"Link" means more than a symbolic link. On Windows a folder can also be a <i>junction</i>
 * (what {@code mklink /J} makes, no special rights needed), which Java reports as a directory
 * and not as a symbolic link, so {@code Files.walk} walks straight into it. Java marks such a
 * folder, and every other Windows reparse point, as "other"; that is what {@link #isLink} reads.
 */
final class FileTrees {

    private FileTrees() {
    }

    /**
     * True when the entry these attributes belong to is not what it seems: a symbolic link, or a
     * folder that is also "other" (a Windows junction or mount point). The attributes must have
     * been read without following links, as a file walk reads them.
     */
    static boolean isLink(BasicFileAttributes attributes) {
        return attributes.isSymbolicLink() || (attributes.isDirectory() && attributes.isOther());
    }

    /**
     * Deletes the folder and everything in it. A link found inside is removed as a link; what it
     * points at is left alone. Does nothing when there is no such folder.
     *
     * @return false when something could not be deleted, so the folder is still there
     */
    static boolean delete(Path folder) {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            return true;
        }
        boolean[] complete = {true};
        try {
            // walkFileTree does not follow symbolic links unless asked to; junctions are turned away below.
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {

                @Override
                public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                    if (isLink(attributes)) {
                        remove(directory);
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    remove(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException failure) {
                    remove(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException failure) {
                    remove(directory);
                    return FileVisitResult.CONTINUE;
                }

                /** Removes the entry itself: for a link that is the link, never its target. */
                private void remove(Path entry) {
                    try {
                        Files.deleteIfExists(entry);
                    } catch (IOException | RuntimeException e) {
                        complete[0] = false;
                    }
                }
            });
        } catch (IOException | RuntimeException e) {
            return false;
        }
        return complete[0];
    }
}
