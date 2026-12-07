package com.gleanerdispatch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.system.ApplicationHome;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Finds the app's home: the folder that holds {@code config/} (hand-edited YAML) and
 * {@code data/} (the database, transcripts, the outbox). application.yaml builds the two
 * folders' defaults from it as {@code ${gleaner.home}/config} and {@code ${gleaner.home}/data}.
 *
 * <p>The home must not depend on the folder the app happens to be started from: started from
 * the wrong one, it would run without any plans and quietly do nothing. So unless
 * {@code GLEANER_HOME} names it, the home is searched for: the folder the app's own jar is in
 * and the current folder, and each of their parents, the first that has
 * {@code config/plans.yaml} in it. That finds the repository whether the app is started with
 * {@code java -jar backend/build/libs/...} from anywhere or with {@code gradlew bootRun}.
 *
 * <p>When no home is found and the folders are not both set by hand ({@code GLEANER_CONFIG_DIR},
 * {@code GLEANER_DATA_DIR}), the app refuses to start and says what to set.
 *
 * <p>Registered in META-INF/spring.factories, so it runs before any bean exists.
 */
public class GleanerHome implements EnvironmentPostProcessor {

    static final String PROPERTY = "gleaner.home";
    private static final Path MARKER = Path.of("config", "plans.yaml");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment.containsProperty(PROPERTY)) {
            return;
        }
        List<Path> startingPoints = List.of(
                new ApplicationHome(GleanerDispatchApplication.class).getDir().toPath(), Path.of(""));
        Optional<Path> home = find(startingPoints);
        if (home.isPresent()) {
            // Lowest priority: anything the owner sets wins over what was found.
            environment.getPropertySources().addLast(
                    new MapPropertySource("gleanerHome", Map.of(PROPERTY, home.get().toString())));
            return;
        }
        refuseUnlessFoldersAreSet(environment, startingPoints);
    }

    /** With no home, the app can only start when both folders are named outright. */
    static void refuseUnlessFoldersAreSet(ConfigurableEnvironment environment, List<Path> searched) {
        try {
            environment.getRequiredProperty("gleaner.config-dir");
            environment.getRequiredProperty("gleaner.data-dir");
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IllegalStateException(("Gleaner Dispatch could not find its home folder: no config/plans.yaml in %s"
                    + " or in any folder above them. Set GLEANER_HOME to the folder that holds config/ and data/"
                    + " (the repository's folder), or set GLEANER_CONFIG_DIR and GLEANER_DATA_DIR.")
                    .formatted(searched.stream().map(p -> p.toAbsolutePath().normalize().toString()).toList()));
        }
    }

    /** The first folder, going up from each starting point in turn, that has {@code config/plans.yaml} in it. */
    static Optional<Path> find(List<Path> startingPoints) {
        Set<Path> candidates = new LinkedHashSet<>();
        for (Path start : startingPoints) {
            for (Path folder = start.toAbsolutePath().normalize(); folder != null; folder = folder.getParent()) {
                candidates.add(folder);
            }
        }
        return candidates.stream().filter(folder -> Files.isRegularFile(folder.resolve(MARKER))).findFirst();
    }
}
