package com.gleanerdispatch;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * For tests that write task files: a throw-away copy of src/test/resources/test-config, so the
 * shared test config is never changed. Point {@code gleaner.config-dir} at it with
 * {@code @DynamicPropertySource}.
 */
final class TestConfigDir {

    private static final Path SOURCE = Path.of("src/test/resources/test-config");

    private TestConfigDir() {
    }

    static Path fresh() {
        try {
            Files.createDirectories(Path.of("build/test-data"));
            Path copy = Files.createTempDirectory(Path.of("build/test-data"), "config-");
            List<Path> files;
            try (Stream<Path> walk = Files.walk(SOURCE)) {
                files = walk.toList();
            }
            for (Path file : files) {
                Path target = copy.resolve(SOURCE.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(file, target);
                }
            }
            return copy;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
