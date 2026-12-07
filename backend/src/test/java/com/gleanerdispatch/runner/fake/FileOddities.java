package com.gleanerdispatch.runner.fake;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Makes the awkward things an agent can leave in its folder, the way each system makes them, for
 * the fake agents and for tests. Uses only the JDK and the system's own command prompt.
 */
public final class FileOddities {

    private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    /** A file name that is fine on Linux and macOS, and one Java cannot make a path of on Windows. */
    public static final String TRAILING_SPACE_NAME = "trailing space ";

    private FileOddities() {
    }

    /**
     * Makes {@code link} a link to the folder {@code target}, of the kind anyone may make: a
     * junction on Windows ({@code mklink /J}; a symbolic link would need special rights there),
     * a symbolic link everywhere else.
     */
    public static void folderLink(Path link, Path target) throws IOException, InterruptedException {
        if (WINDOWS) {
            commandPrompt("mklink", "/J", link.toAbsolutePath().toString(), target.toAbsolutePath().toString());
        } else {
            Files.createSymbolicLink(link, target.toAbsolutePath());
        }
        if (!Files.exists(link.resolve("."))) {
            throw new IOException("The link " + link + " was not made.");
        }
    }

    /** Writes a small file named {@link #TRAILING_SPACE_NAME} into the folder. */
    public static void trailingSpaceFile(Path folder) throws IOException, InterruptedException {
        if (WINDOWS) {
            // Only a \\?\ path gets such a name past Windows' own tidying of names.
            commandPrompt("echo odd> \"" + extended(folder) + "\"");
        } else {
            Files.writeString(folder.resolve(TRAILING_SPACE_NAME), "odd\n");
        }
    }

    /** Removes that file again, if it is there. Java cannot delete it on Windows, and neither can a build's clean-up. */
    public static void removeTrailingSpaceFile(Path folder) throws IOException, InterruptedException {
        if (!Files.isDirectory(folder)) {
            return;
        }
        if (WINDOWS) {
            commandPrompt("del /f /q \"" + extended(folder) + "\""); // says nothing when there is no such file
        } else {
            Files.deleteIfExists(folder.resolve(TRAILING_SPACE_NAME));
        }
        try (Stream<Path> entries = Files.list(folder)) {
            if (entries.anyMatch(entry -> entry.getFileName().toString().equals(TRAILING_SPACE_NAME))) {
                throw new IOException("The file '" + TRAILING_SPACE_NAME + "' is still in " + folder + ".");
            }
        }
    }

    private static String extended(Path folder) {
        return "\\\\?\\" + folder.toAbsolutePath().normalize() + "\\" + TRAILING_SPACE_NAME;
    }

    private static void commandPrompt(String... command) throws IOException, InterruptedException {
        String[] full = new String[command.length + 2];
        full[0] = "cmd";
        full[1] = "/c";
        System.arraycopy(command, 0, full, 2, command.length);
        Process process = new ProcessBuilder(full).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        process.getOutputStream().close();
        if (!process.waitFor(1, TimeUnit.MINUTES) || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IOException("cmd /c " + String.join(" ", command) + " failed.");
        }
    }
}
