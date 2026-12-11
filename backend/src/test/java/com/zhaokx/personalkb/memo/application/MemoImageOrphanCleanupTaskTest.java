package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.infrastructure.storage.LocalFileStorage;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 20.5 孤儿清扫：只删「本应用生成的图片键 + 两个引用表都没有 + 超过宽限期」的文件；
 * 文档文件、临时文件、新上传（行还没提交）与仍有引用的图片一律保留。
 */
class MemoImageOrphanCleanupTaskTest {

    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");
    private static final Instant OLD = NOW.minus(48, ChronoUnit.HOURS);

    private final MemoImageRepository imageRepository = mock(MemoImageRepository.class);
    private final DocumentRepository documentRepository = mock(DocumentRepository.class);

    private MemoImageOrphanCleanupTask task(Path dir) {
        MemoVisionProperties properties = new MemoVisionProperties(
                true, "glm-4.1v-thinking-flash", 60, 300, 300_000L, true, 24, 86_400_000L, 600_000L);
        return new MemoImageOrphanCleanupTask(properties, imageRepository, documentRepository,
                new LocalFileStorage(dir));
    }

    private static Path write(Path dir, String name, Instant modified) throws IOException {
        Path file = dir.resolve(name);
        Files.writeString(file, "x");
        Files.setLastModifiedTime(file, FileTime.from(modified));
        return file;
    }

    @Test
    void cleanup_deletesOnlyOldUnreferencedAppImages(@TempDir Path dir) throws IOException {
        String referencedImage = UUID.randomUUID() + ".jpg";
        String referencedDocument = UUID.randomUUID() + ".pdf";
        String orphanImage = UUID.randomUUID() + ".png";
        String freshImage = UUID.randomUUID() + ".webp";
        String documentFile = UUID.randomUUID() + ".txt";
        String tempFile = "upload-123.tmp";

        when(imageRepository.findAllStorageKeys()).thenReturn(List.of(referencedImage));
        when(documentRepository.findAllStorageKeys()).thenReturn(List.of(referencedDocument));
        write(dir, referencedImage, OLD);
        write(dir, referencedDocument, OLD);
        write(dir, orphanImage, OLD);
        write(dir, freshImage, NOW.minusSeconds(60));
        write(dir, documentFile, OLD);
        write(dir, tempFile, OLD);

        int removed = task(dir).cleanup(NOW);

        assertThat(removed).isEqualTo(1);
        assertThat(Files.exists(dir.resolve(orphanImage))).isFalse();
        assertThat(Files.exists(dir.resolve(referencedImage))).isTrue();
        assertThat(Files.exists(dir.resolve(referencedDocument))).isTrue();
        assertThat(Files.exists(dir.resolve(freshImage))).as("宽限期内不删（并发上传保护）").isTrue();
        assertThat(Files.exists(dir.resolve(documentFile))).as("非图片扩展名的文档文件不删").isTrue();
        assertThat(Files.exists(dir.resolve(tempFile))).as("临时文件不删").isTrue();
    }

    @Test
    void isAppImageKey_onlyAcceptsServerGeneratedImageKeys() {
        assertThat(MemoImageOrphanCleanupTask.isAppImageKey(UUID.randomUUID() + ".jpg")).isTrue();
        assertThat(MemoImageOrphanCleanupTask.isAppImageKey(UUID.randomUUID() + ".JPEG")).isTrue();
        assertThat(MemoImageOrphanCleanupTask.isAppImageKey(UUID.randomUUID() + ".webp")).isTrue();
        assertThat(MemoImageOrphanCleanupTask.isAppImageKey("upload-1.tmp")).isFalse();
        assertThat(MemoImageOrphanCleanupTask.isAppImageKey(UUID.randomUUID() + ".pdf")).isFalse();
        assertThat(MemoImageOrphanCleanupTask.isAppImageKey("not-a-uuid.png")).isFalse();
        assertThat(MemoImageOrphanCleanupTask.isAppImageKey(null)).isFalse();
    }

    @Test
    void cleanup_whenReferenceQueryFails_deletesNothing(@TempDir Path dir) throws IOException {
        when(imageRepository.findAllStorageKeys()).thenThrow(new IllegalStateException("db down"));
        String orphanImage = UUID.randomUUID() + ".png";
        write(dir, orphanImage, OLD);
        try {
            task(dir).cleanup(NOW);
        } catch (RuntimeException expected) {
            // 定时任务入口会吞掉；这里断言「调用失败时不删文件」的底层行为。
        }
        assertThat(Files.exists(dir.resolve(orphanImage))).isTrue();
    }
}
