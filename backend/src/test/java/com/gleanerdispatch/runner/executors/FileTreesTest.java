package com.gleanerdispatch.runner.executors;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gleanerdispatch.runner.RunnerFixtures;
import com.gleanerdispatch.runner.fake.FileOddities;

/**
 * Deleting a folder an agent wrote in. The link in these tests is the kind anyone may make on the
 * system the test runs on: a junction on Windows, a symbolic link on Linux and macOS.
 */
class FileTreesTest {

    private Path scratch;
    private Path outside;
    private Path sentinel;

    @BeforeEach
    void setUp() throws Exception {
        Path dir = RunnerFixtures.tempDir("file-trees-");
        scratch = Files.createDirectories(dir.resolve("scratch"));
        outside = Files.createDirectories(dir.resolve("outside").resolve("deeper"));
        sentinel = outside.resolve("sentinel.txt");
        Files.writeString(sentinel, "must survive\n");
        Files.writeString(outside.resolveSibling("also.txt"), "must survive too\n");
    }

    @Test
    void deletingAFolderRemovesALinkInItButNeverWhatTheLinkPointsAt() throws Exception {
        Files.writeString(scratch.resolve("own.txt"), "the agent's\n");
        Path nested = Files.createDirectories(scratch.resolve("a").resolve("b"));
        Files.writeString(nested.resolve("own.txt"), "the agent's\n");
        // One link at the top and one further down, both to a folder that holds a file and a sub-folder.
        FileOddities.folderLink(scratch.resolve("linked"), outside.getParent());
        FileOddities.folderLink(nested.resolve("linked"), outside);
        assertThat(scratch.resolve("linked").resolve("deeper").resolve("sentinel.txt")).exists();

        assertThat(FileTrees.delete(scratch)).isTrue();

        assertThat(Files.exists(scratch, LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(sentinel).hasContent("must survive\n");
        assertThat(outside.resolveSibling("also.txt")).hasContent("must survive too\n");
    }

    @Test
    void aFolderThatIsItselfALinkIsRemovedAsALink() throws Exception {
        Path link = scratch.resolve("linked");
        FileOddities.folderLink(link, outside);

        assertThat(FileTrees.delete(link)).isTrue();

        assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(sentinel).hasContent("must survive\n");
    }

    @Test
    void deletingWhatIsNotThereIsFine() {
        assertThat(FileTrees.delete(scratch.resolve("no-such-folder"))).isTrue();
    }
}
