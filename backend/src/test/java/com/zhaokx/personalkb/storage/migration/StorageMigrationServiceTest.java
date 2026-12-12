package com.zhaokx.personalkb.storage.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.document.infrastructure.storage.LocalFileStorage;
import com.zhaokx.personalkb.storage.migration.MigrationReport.Action;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 迁移清单预演、幂等复制、回读校验、冲突不覆盖、失败回滚与反向同步。 */
class StorageMigrationServiceTest {

    private static final Set<String> REFS = Set.of("a.txt", "b.png");

    private final StorageMigrationService service = new StorageMigrationService();

    @Test
    void dryRunListsPlannedAndSkipsUnreferencedWithoutWriting(
            @TempDir Path sourceDir, @TempDir Path targetDir, @TempDir Path work) throws IOException {
        write(sourceDir, "a.txt", "alpha");
        write(sourceDir, "b.png", "beta");
        write(sourceDir, "orphan.log", "unrelated");
        Path manifest = work.resolve("dry-run.tsv");

        MigrationReport report = service.dryRun(new LocalFileStorage(sourceDir),
                new LocalFileStorage(targetDir), options(true, manifest));

        assertThat(report.count(Action.PLANNED)).isEqualTo(2);
        assertThat(report.count(Action.SKIPPED_UNREFERENCED)).isEqualTo(1);
        assertThat(Files.exists(targetDir.resolve("a.txt"))).isFalse();
        assertThat(Files.readString(manifest, StandardCharsets.UTF_8)).contains("PLANNED");
    }

    @Test
    void copyIsIdempotentAndReadBackVerified(
            @TempDir Path sourceDir, @TempDir Path targetDir, @TempDir Path work) throws IOException {
        write(sourceDir, "a.txt", "alpha");
        write(sourceDir, "b.png", "beta");
        write(sourceDir, "orphan.log", "unrelated");
        LocalFileStorage source = new LocalFileStorage(sourceDir);
        LocalFileStorage target = new LocalFileStorage(targetDir);

        MigrationReport first = service.copy(source, target, options(false, work.resolve("m1.tsv")));
        assertThat(first.count(Action.COPIED)).isEqualTo(2);
        assertThat(Files.readString(targetDir.resolve("a.txt"))).isEqualTo("alpha");
        assertThat(Files.exists(targetDir.resolve("orphan.log"))).isFalse();

        MigrationReport second = service.copy(source, target, options(false, work.resolve("m2.tsv")));
        assertThat(second.count(Action.ALREADY_PRESENT)).isEqualTo(2);
        assertThat(second.count(Action.COPIED)).isZero();

        MigrationReport verify = service.verify(source, target, options(false, work.resolve("v.tsv")));
        assertThat(verify.hasFailures()).isFalse();
        assertThat(verify.count(Action.ALREADY_PRESENT)).isEqualTo(2);
    }

    @Test
    void conflictIsNeverOverwritten(@TempDir Path sourceDir, @TempDir Path targetDir,
            @TempDir Path work) throws IOException {
        write(sourceDir, "a.txt", "source-version");
        write(sourceDir, "b.png", "beta");
        LocalFileStorage source = new LocalFileStorage(sourceDir);
        LocalFileStorage target = new LocalFileStorage(targetDir);
        service.copy(source, target, options(false, work.resolve("copy.tsv")));
        Files.writeString(targetDir.resolve("a.txt"), "target-version");

        MigrationReport report = service.copy(source, target, options(false, work.resolve("again.tsv")));

        assertThat(report.hasConflicts()).isTrue();
        assertThat(report.count(Action.CONFLICT)).isEqualTo(1);
        assertThat(Files.readString(targetDir.resolve("a.txt"))).isEqualTo("target-version");
    }

    @Test
    void verifyReportsMissingTargetAndMissingSourceReference(
            @TempDir Path sourceDir, @TempDir Path targetDir, @TempDir Path work) throws IOException {
        write(sourceDir, "a.txt", "alpha");
        write(sourceDir, "b.png", "beta");
        LocalFileStorage source = new LocalFileStorage(sourceDir);
        LocalFileStorage target = new LocalFileStorage(targetDir);
        service.copy(source, target, options(false, work.resolve("copy.tsv")));
        target.delete("b.png");
        MigrationOptions options = new MigrationOptions(false, false, false,
                Set.of("a.txt", "b.png", "missing-from-source.txt"),
                work.resolve("verify.tsv"), "local:source", "local:target");

        MigrationReport report = service.verify(source, target, options);

        assertThat(report.hasFailures()).isTrue();
        assertThat(report.items()).anyMatch(item -> item.key().equals("b.png")
                && item.action() == Action.MISSING);
        assertThat(report.items()).anyMatch(item -> item.key().equals("missing-from-source.txt")
                && item.action() == Action.MISSING);
    }

    @Test
    void rollbackDeletesOnlyCopiedItemsThatStillMatchManifest(
            @TempDir Path sourceDir, @TempDir Path targetDir, @TempDir Path work) throws IOException {
        write(sourceDir, "a.txt", "alpha");
        write(sourceDir, "b.png", "beta");
        LocalFileStorage source = new LocalFileStorage(sourceDir);
        LocalFileStorage target = new LocalFileStorage(targetDir);
        Path manifest = work.resolve("copy.tsv");
        service.copy(source, target, options(false, manifest));
        Files.writeString(targetDir.resolve("a.txt"), "changed-after-copy");

        MigrationReport report = service.rollback(target, manifest, "local:target");

        assertThat(report.count(Action.DELETED)).isEqualTo(1);
        assertThat(report.count(Action.ROLLBACK_SKIPPED)).isEqualTo(1);
        assertThat(Files.readString(targetDir.resolve("a.txt"))).isEqualTo("changed-after-copy");
        assertThat(Files.exists(targetDir.resolve("b.png"))).isFalse();
    }

    @Test
    void reverseSyncRestoresNewObjectsButNeverOverwritesLocal(
            @TempDir Path localDir, @TempDir Path remoteDir, @TempDir Path work) throws IOException {
        write(remoteDir, "a.txt", "from-r2");
        write(remoteDir, "c.jpg", "new-image");
        LocalFileStorage local = new LocalFileStorage(localDir);
        LocalFileStorage remote = new LocalFileStorage(remoteDir);
        MigrationOptions options = new MigrationOptions(false, false, false,
                Set.of("a.txt", "c.jpg"), work.resolve("reverse.tsv"), "local:r2", "local:local");

        MigrationReport first = service.reverseSync(remote, local, options);
        assertThat(first.count(Action.RESTORED)).isEqualTo(2);
        assertThat(Files.readString(localDir.resolve("c.jpg"))).isEqualTo("new-image");

        MigrationReport second = service.reverseSync(remote, local, options);
        assertThat(second.count(Action.ALREADY_PRESENT)).isEqualTo(2);

        Files.writeString(localDir.resolve("a.txt"), "local-edit");
        MigrationReport conflict = service.reverseSync(remote, local, options);
        assertThat(conflict.hasConflicts()).isTrue();
        assertThat(Files.readString(localDir.resolve("a.txt"))).isEqualTo("local-edit");
    }

    @Test
    void copyWithoutReferencesRefusesToUploadEverything(@TempDir Path sourceDir,
            @TempDir Path targetDir, @TempDir Path work) throws IOException {
        write(sourceDir, "a.txt", "alpha");
        MigrationOptions options = new MigrationOptions(false, false, false, null,
                work.resolve("unsafe.tsv"), "local:source", "local:target");
        assertThatThrownBy(() -> service.copy(new LocalFileStorage(sourceDir),
                new LocalFileStorage(targetDir), options))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("引用清单");
    }

    @Test
    void reverseSyncWithoutReferencesRefusesToPullEverything(@TempDir Path localDir,
            @TempDir Path remoteDir, @TempDir Path work) throws IOException {
        write(remoteDir, "a.txt", "alpha");
        MigrationOptions options = new MigrationOptions(false, false, false, null,
                work.resolve("unsafe-reverse.tsv"), "local:r2", "local:local");
        assertThatThrownBy(() -> service.reverseSync(new LocalFileStorage(remoteDir),
                new LocalFileStorage(localDir), options))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("引用清单");
    }

    private static MigrationOptions options(boolean dryRun, Path manifest) {
        return new MigrationOptions(dryRun, false, false, REFS, manifest, "local:source",
                "local:target");
    }

    private static void write(Path dir, String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content, StandardCharsets.UTF_8);
    }
}
