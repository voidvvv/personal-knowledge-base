package com.zhaokx.personalkb.storage.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.document.infrastructure.storage.LocalFileStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 生产引用明细与本地实际文件的大小/SHA256 逐项核对。 */
class ReferenceReconcilerTest {

    @Test
    void reconcileClassifiesOkSizeShaAndMissing(@TempDir Path sourceDir, @TempDir Path work)
            throws IOException {
        write(sourceDir, "doc-ok.md", "alpha");
        write(sourceDir, "doc-bad-size.md", "beta");
        write(sourceDir, "doc-bad-sha.md", "gamma");
        write(sourceDir, "img.jpg", "img");
        String okSha = MigrationDigest.sha256Hex("alpha".getBytes(StandardCharsets.UTF_8));
        String badSha = "0".repeat(64);
        Path details = work.resolve("details.tsv");
        Files.writeString(details, """
                # storage-reference-details v1
                #key\tkind\tsize\tsha256
                doc-ok.md\tDOCUMENT\t5\t%s
                doc-bad-size.md\tDOCUMENT\t99\t%s
                doc-bad-sha.md\tDOCUMENT\t5\t%s
                img.jpg\tMEMO_IMAGE\t3\t
                missing.jpg\tMEMO_IMAGE\t10\t
                """.formatted(okSha,
                MigrationDigest.sha256Hex("beta".getBytes(StandardCharsets.UTF_8)), badSha),
                StandardCharsets.UTF_8);

        var parsed = ReferenceReconciler.readDetails(details);
        assertThat(parsed).hasSize(5);

        ReferenceReconciler.Report report = ReferenceReconciler.reconcile(
                new LocalFileStorage(sourceDir), parsed, work.resolve("reconcile.tsv"));

        assertThat(report.count(ReferenceReconciler.Status.OK)).isEqualTo(2);
        assertThat(report.count(ReferenceReconciler.Status.SIZE_MISMATCH)).isEqualTo(1);
        assertThat(report.count(ReferenceReconciler.Status.SHA_MISMATCH)).isEqualTo(1);
        assertThat(report.count(ReferenceReconciler.Status.MISSING)).isEqualTo(1);
        assertThat(report.hasFailures()).isTrue();
        assertThat(report.summary()).contains("ok=2", "sizeMismatch=1", "shaMismatch=1",
                "missing=1");
        assertThat(Files.exists(work.resolve("reconcile.tsv"))).isTrue();
        assertThat(Files.exists(work.resolve("reconcile.tsv.json"))).isTrue();
        assertThat(Files.readString(work.resolve("reconcile.tsv"), StandardCharsets.UTF_8))
                .contains("doc-ok.md", "SIZE_MISMATCH", "SHA_MISMATCH", "MISSING");
    }

    @Test
    void allMatchingReferencesHaveNoFailures(@TempDir Path sourceDir, @TempDir Path work)
            throws IOException {
        write(sourceDir, "a.txt", "alpha");
        String sha = MigrationDigest.sha256Hex("alpha".getBytes(StandardCharsets.UTF_8));
        Path details = work.resolve("details.tsv");
        Files.writeString(details, "a.txt\tDOCUMENT\t5\t" + sha + "\n", StandardCharsets.UTF_8);

        ReferenceReconciler.Report report = ReferenceReconciler.reconcile(
                new LocalFileStorage(sourceDir), ReferenceReconciler.readDetails(details),
                work.resolve("ok.tsv"));

        assertThat(report.hasFailures()).isFalse();
        assertThat(report.count(ReferenceReconciler.Status.OK)).isEqualTo(1);
    }

    private static void write(Path dir, String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content, StandardCharsets.UTF_8);
    }
}
