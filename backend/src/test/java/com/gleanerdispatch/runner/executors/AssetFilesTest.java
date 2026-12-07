package com.gleanerdispatch.runner.executors;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gleanerdispatch.runner.RunnerFixtures;
import com.gleanerdispatch.runner.executors.AssetFiles.Limits;
import com.gleanerdispatch.runner.fake.FileOddities;

/** Looking at what an asset run left, and copying it out, without ever going through a link. */
class AssetFilesTest {

    private static final Limits ROOMY = new Limits(100, 1_000_000, 1_000);

    private Path dir;
    private Path scratch;

    @BeforeEach
    void setUp() throws Exception {
        dir = RunnerFixtures.tempDir("asset-files-");
        scratch = Files.createDirectories(dir.resolve("scratch"));
    }

    @Test
    void theFilesAreListedInAStableOrderWithTheirSize() throws Exception {
        Files.createDirectories(scratch.resolve("images"));
        Files.writeString(scratch.resolve("report.md"), "12345");
        Files.writeString(scratch.resolve("images").resolve("b.svg"), "123");
        Files.writeString(scratch.resolve("images").resolve("a.svg"), "12");
        Files.createDirectories(scratch.resolve("empty"));

        AssetFiles found = AssetFiles.collect(scratch, ROOMY);

        assertThat(found.files()).extracting(found::name).containsExactly("images/a.svg", "images/b.svg", "report.md");
        assertThat(found.bytes()).isEqualTo(10);
        assertThat(found.overLimit()).isFalse();
        assertThat(found.holdsFiles()).isTrue();
        assertThat(found.leftOutNote()).isEmpty();
    }

    @Test
    void aLinkedFolderIsNeverEnteredAndNothingBehindItIsDelivered() throws Exception {
        // A junction on Windows, a symbolic link elsewhere: the kind of link anyone may make.
        Path outside = Files.createDirectories(dir.resolve("outside").resolve("deeper"));
        Files.writeString(outside.resolve("sentinel.txt"), "not for the outbox\n");
        Files.writeString(scratch.resolve("own.txt"), "the agent's\n");
        Path nested = Files.createDirectories(scratch.resolve("nested"));
        FileOddities.folderLink(scratch.resolve("linked"), outside.getParent());
        FileOddities.folderLink(nested.resolve("linked"), outside);

        AssetFiles found = AssetFiles.collect(scratch, ROOMY);

        assertThat(found.files()).extracting(found::name).containsExactly("own.txt");
        assertThat(found.leftOut()).containsExactlyInAnyOrder("linked", "nested/linked");
        assertThat(found.leftOutNote()).contains("Left out").contains("nested/linked");

        Path target = dir.resolve("outbox").resolve("delivery");
        AssetDelivery.deliver(found, target);

        try (var delivered = Files.walk(target)) {
            assertThat(delivered.filter(Files::isRegularFile).map(p -> target.relativize(p).toString()))
                    .containsExactly("own.txt");
        }
        assertThat(target.resolve("own.txt")).hasContent("the agent's\n");
        assertThat(outside.resolve("sentinel.txt")).hasContent("not for the outbox\n");
    }

    @Test
    void aFolderThatHoldsOnlyLinksHoldsNothingToKeep() throws Exception {
        Path outside = Files.createDirectories(dir.resolve("outside"));
        Files.writeString(outside.resolve("sentinel.txt"), "not the agent's\n");
        FileOddities.folderLink(scratch.resolve("linked"), outside);

        AssetFiles found = AssetFiles.collect(scratch, ROOMY);

        assertThat(found.files()).isEmpty();
        assertThat(found.holdsFiles()).isFalse();
        assertThat(found.leftOut()).containsExactly("linked");
    }

    @Test
    void theWalkStopsAtTheFirstFileOverTheLimit() throws Exception {
        for (int i = 0; i < 50; i++) {
            Files.writeString(scratch.resolve("file-" + i + ".txt"), "x");
        }

        AssetFiles found = AssetFiles.collect(scratch, new Limits(5, 1_000_000, 1_000));

        assertThat(found.overLimit()).isTrue();
        assertThat(found.holdsFiles()).isTrue();
        // It did not go on to list the other 44.
        assertThat(found.files()).hasSize(6);
    }

    @Test
    void theWalkStopsWhenTheFilesAreTooLargeTogether() throws Exception {
        for (int i = 0; i < 50; i++) {
            Files.writeString(scratch.resolve("file-" + i + ".txt"), "0123456789");
        }

        AssetFiles found = AssetFiles.collect(scratch, new Limits(100, 35, 1_000));

        assertThat(found.overLimit()).isTrue();
        assertThat(found.files()).hasSize(4);
        assertThat(found.bytes()).isEqualTo(40);
    }

    @Test
    void foldersCountTowardsTheLimitOnEntriesSoAnEmptyTreeCannotGoOnForEver() throws Exception {
        for (int i = 0; i < 50; i++) {
            Files.createDirectories(scratch.resolve("folder-" + i).resolve("inner"));
        }

        AssetFiles found = AssetFiles.collect(scratch, new Limits(100, 1_000_000, 20));

        assertThat(found.overLimit()).isTrue();
        assertThat(found.files()).isEmpty();
        // Not a file in sight, and still too much to tell: such a folder is kept, not thrown away.
        assertThat(found.holdsFiles()).isTrue();
    }

    @Test
    void onlyTheFirstFewLeftOutEntriesAreNamed() throws Exception {
        Path outside = Files.createDirectories(dir.resolve("outside"));
        for (int i = 0; i < AssetFiles.LEFT_OUT_NAMED + 3; i++) {
            FileOddities.folderLink(scratch.resolve("linked-" + i), outside);
        }

        AssetFiles found = AssetFiles.collect(scratch, ROOMY);

        assertThat(found.leftOut()).hasSize(AssetFiles.LEFT_OUT_NAMED);
        assertThat(found.leftOutUnnamed()).isEqualTo(3);
        assertThat(found.leftOutNote()).endsWith(" and 3 more.");
    }

    @Test
    void aDeliveryNeverReplacesAFolderThatIsAlreadyThere() throws Exception {
        Files.writeString(scratch.resolve("own.txt"), "new\n");
        Path target = Files.createDirectories(dir.resolve("outbox").resolve("delivery"));
        Files.writeString(target.resolve("keep.txt"), "earlier\n");

        AssetFiles found = AssetFiles.collect(scratch, ROOMY);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> AssetDelivery.deliver(found, target))
                .isInstanceOf(java.io.IOException.class);

        assertThat(target.resolve("keep.txt")).hasContent("earlier\n");
        assertThat(target.resolve("own.txt")).doesNotExist();
        // Nothing half-copied is left next to it either.
        try (var outbox = Files.list(target.getParent())) {
            assertThat(outbox).containsExactly(target);
        }
    }
}
