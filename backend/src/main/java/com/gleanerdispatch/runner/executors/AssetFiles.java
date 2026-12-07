package com.gleanerdispatch.runner.executors;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * What an asset run left in its scratch folder: the regular files that can be delivered, in a
 * stable order, and what was left out.
 *
 * <p>Left out is everything that is not a plain file of the folder itself: links of any kind
 * (never followed, see {@link FileTrees#isLink}), other special files, and anything whose real
 * place on disk turns out to be outside the folder. A link could point at any file on this
 * computer, so none of that is ever read or delivered.
 *
 * <p>The limits are applied while walking, not afterwards: the walk stops at the first entry
 * that goes over one, so a folder with a million files costs no more memory than one with a few
 * hundred. {@link #overLimit} then says that the list is not the whole folder.
 *
 * @param folder        the folder that was looked at
 * @param files         the files to deliver, sorted by path; not all of them when {@code overLimit}
 * @param bytes         their size together
 * @param leftOut       names, relative to the folder, of what was left out; at most {@link #LEFT_OUT_NAMED}
 * @param leftOutUnnamed how many more were left out than {@code leftOut} names
 * @param overLimit     true when the walk stopped because the folder holds more than {@link Limits} allow
 */
record AssetFiles(Path folder, List<Path> files, long bytes, List<String> leftOut, int leftOutUnnamed, boolean overLimit) {

    /** How many left-out entries are named in a run's message; the rest are only counted. */
    static final int LEFT_OUT_NAMED = 20;

    /**
     * How much an asset run may deliver.
     *
     * @param files   regular files
     * @param bytes   their size together
     * @param entries everything in the folder, sub-folders and left-out entries included; this is
     *                what bounds the walk when a folder holds few files but very many of the rest
     */
    record Limits(int files, long bytes, int entries) {

        static final Limits DEFAULT = new Limits(200, 500L * 1024 * 1024, 5_000);

        /** The limits as the end of a sentence: "more than an asset run may deliver (...)". */
        String describe() {
            return "%d files, %d bytes, %d entries counting sub-folders".formatted(files, bytes, entries);
        }
    }

    /** True when the folder holds at least one file worth keeping: something to deliver, or too much to tell. */
    boolean holdsFiles() {
        return overLimit || !files.isEmpty();
    }

    /** A sentence for the run's message about what was left out, or nothing. */
    String leftOutNote() {
        if (leftOut.isEmpty()) {
            return "";
        }
        String more = leftOutUnnamed == 0 ? "" : " and %d more".formatted(leftOutUnnamed);
        return " Left out (links and other special files are never delivered): " + String.join(", ", leftOut) + more + ".";
    }

    /** A file's path relative to the folder, with forward slashes on every system, for messages. */
    String name(Path file) {
        return folder.relativize(file).toString().replace('\\', '/');
    }

    /**
     * Looks at the folder without ever going through a link.
     *
     * @throws IOException when the folder, or an entry in it, cannot be read. The list would be
     *                     incomplete then, so there is none.
     */
    static AssetFiles collect(Path folder, Limits limits) throws IOException {
        Walk walk = new Walk(folder, limits);
        try {
            // Not following links is walkFileTree's default for symbolic links; the visitor turns the other kinds away.
            Files.walkFileTree(folder, walk);
        } catch (InvalidPathException e) {
            throw new IOException("A file name in " + folder + " cannot be handled on this system: " + e.getMessage(), e);
        }
        List<Path> files = walk.files.stream().sorted().toList();
        return new AssetFiles(folder, files, walk.bytes, List.copyOf(walk.leftOut), walk.leftOutUnnamed, walk.overLimit);
    }

    /** One walk over the folder. Holds at most {@code limits.files() + 1} paths and {@link #LEFT_OUT_NAMED} names. */
    private static final class Walk extends SimpleFileVisitor<Path> {

        private final Path folder;
        private final Path realFolder;
        private final Limits limits;
        private final List<Path> files = new ArrayList<>();
        private final List<String> leftOut = new ArrayList<>();
        private long bytes;
        private int entries;
        private int leftOutUnnamed;
        private boolean overLimit;

        Walk(Path folder, Limits limits) throws IOException {
            this.folder = folder;
            this.realFolder = folder.toRealPath();
            this.limits = limits;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
            if (directory.equals(folder)) {
                return FileVisitResult.CONTINUE;
            }
            if (!count()) {
                return FileVisitResult.TERMINATE;
            }
            if (FileTrees.isLink(attributes) || !isInside(directory)) {
                leaveOut(directory);
                return FileVisitResult.SKIP_SUBTREE;
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
            if (!count()) {
                return FileVisitResult.TERMINATE;
            }
            if (!attributes.isRegularFile() || !isInside(file)) {
                leaveOut(file);
                return FileVisitResult.CONTINUE;
            }
            files.add(file);
            bytes += attributes.size();
            if (files.size() > limits.files() || bytes > limits.bytes()) {
                overLimit = true;
                return FileVisitResult.TERMINATE;
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
            throw new IOException("'%s' cannot be read (%s).".formatted(name(file), describe(failure)), failure);
        }

        /** Counts one more entry. False when that is one too many. */
        private boolean count() {
            if (++entries > limits.entries()) {
                overLimit = true;
                return false;
            }
            return true;
        }

        /**
         * True when the entry really is where its path says: inside the folder. An entry reached
         * through a link of a kind {@link FileTrees#isLink} does not know would fail this.
         */
        private boolean isInside(Path entry) throws IOException {
            try {
                return entry.toRealPath().startsWith(realFolder);
            } catch (IOException | InvalidPathException e) {
                throw new IOException("'%s' cannot be read (%s). Is its name one this system cannot handle?"
                        .formatted(name(entry), describe(e)), e);
            }
        }

        private void leaveOut(Path entry) {
            if (leftOut.size() < LEFT_OUT_NAMED) {
                leftOut.add(name(entry));
            } else {
                leftOutUnnamed++;
            }
        }

        private String name(Path entry) {
            return folder.relativize(entry).toString().replace('\\', '/');
        }

        private static String describe(Exception failure) {
            return failure.getClass().getSimpleName() + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
        }
    }
}
