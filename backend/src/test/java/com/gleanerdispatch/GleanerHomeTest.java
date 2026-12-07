package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** Where the app looks for its config and data folders, whatever folder it is started from. */
class GleanerHomeTest {

    @TempDir
    Path temp;

    @Test
    void theHomeIsTheFirstFolderGoingUpThatHoldsThePlansFile() throws Exception {
        Path home = temp.resolve("repo");
        Files.createDirectories(home.resolve("config"));
        Files.writeString(home.resolve("config/plans.yaml"), "plans: []\n");
        Path libs = Files.createDirectories(home.resolve("backend/build/libs"));
        Path elsewhere = Files.createDirectories(temp.resolve("elsewhere"));

        assertThat(GleanerHome.find(List.of(libs))).contains(home);
        assertThat(GleanerHome.find(List.of(home))).contains(home);
        // Started from an unrelated folder: the jar's own place still leads home.
        assertThat(GleanerHome.find(List.of(elsewhere, libs))).contains(home);
        assertThat(GleanerHome.find(List.of(elsewhere))).isEmpty();
    }

    @Test
    void hereTheHomeIsTheRepositoryAndTheFoldersFollowFromIt() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addLast(new MapPropertySource("yaml", Map.of(
                "gleaner.config-dir", "${gleaner.home}/config", "gleaner.data-dir", "${gleaner.home}/data")));

        new GleanerHome().postProcessEnvironment(environment, null);

        // The tests run from backend/, one folder below the repository's config/plans.yaml.
        Path repository = Path.of("").toAbsolutePath().getParent();
        assertThat(Path.of(environment.getProperty(GleanerHome.PROPERTY))).isEqualTo(repository);
        assertThat(Path.of(environment.getProperty("gleaner.config-dir"))).isEqualTo(repository.resolve("config"));
    }

    @Test
    void aHomeNamedByTheOwnerIsLeftAlone() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("owner", Map.of(GleanerHome.PROPERTY, "/somewhere")));

        new GleanerHome().postProcessEnvironment(environment, null);

        assertThat(environment.getProperty(GleanerHome.PROPERTY)).isEqualTo("/somewhere");
    }

    @Test
    void foldersThatDependOnAHomeThatWasNotFoundStopTheStart() {
        // Nothing here names the folders, as when the yaml defaults cannot be filled in.
        StandardEnvironment environment = new StandardEnvironment();
        assertThat(GleanerHome.find(List.of(temp))).isEmpty();

        assertThatThrownBy(() -> GleanerHome.refuseUnlessFoldersAreSet(environment, List.of(temp)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GLEANER_HOME").hasMessageContaining("config/plans.yaml");
    }
}
