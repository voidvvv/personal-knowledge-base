package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.FileStorage.StoredObject;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 20.5 图片孤儿清扫（docs/02 §20.5「文件在磁盘、DB 无行」的定期清扫）。
 *
 * <p>只有同时满足以下条件才删，避免误删：
 * <ol>
 *   <li>文件名是服务端生成的 {@code {uuid}.{jpg|jpeg|png|webp}}——文档原始文件是
 *       txt/md/pdf/docx/xlsx/xls/csv，扩展名不会撞上；</li>
 *   <li>既不在 kb_memo_image.storage_key，也不在 kb_document.storage_key 里；</li>
 *   <li>最后修改时间早于宽限期（默认 24 小时）——并发上传「文件刚写、行还没提交」
 *       与临时文件都因此被跳过。</li>
 * </ol>
 * 任一数据库查询失败就整轮放弃（不删任何文件）；单个文件删除失败只记 warning、
 * 不影响其他文件，与 20.5「尽力删除、不报错不回滚」的口径一致。
 * 低频运行（默认 24 小时），可用 MEMO_IMAGE_ORPHAN_CLEANUP_ENABLED 关闭。
 */
@Component
public class MemoImageOrphanCleanupTask {

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");

    private static final Logger log = LoggerFactory.getLogger(MemoImageOrphanCleanupTask.class);

    private final MemoVisionProperties properties;
    private final MemoImageRepository imageRepository;
    private final DocumentRepository documentRepository;
    private final FileStorage fileStorage;

    public MemoImageOrphanCleanupTask(MemoVisionProperties properties,
            MemoImageRepository imageRepository, DocumentRepository documentRepository,
            FileStorage fileStorage) {
        this.properties = properties;
        this.imageRepository = imageRepository;
        this.documentRepository = documentRepository;
        this.fileStorage = fileStorage;
    }

    @Scheduled(fixedDelayString = "${app.memo.vision.orphan-cleanup-interval-ms:86400000}",
            initialDelayString = "${app.memo.vision.orphan-cleanup-initial-delay-ms:600000}")
    public void cleanupExpiredOrphans() {
        if (!properties.orphanCleanupEnabled()) {
            return;
        }
        try {
            int removed = cleanup(Instant.now());
            if (removed > 0) {
                log.info("图片孤儿清扫完成：删除 {} 个无引用且超过宽限期的图片文件", removed);
            }
        } catch (RuntimeException ex) {
            // 数据库或目录读取失败时整轮放弃，绝不在引用集合不完整时删文件。
            log.warn("图片孤儿清扫放弃（引用集合不可用）: {}", ex.getMessage());
        }
    }

    /** 执行一轮清扫，返回删除的文件数。包可见，单元测试直接调用。 */
    public int cleanup(Instant now) {
        Set<String> referenced = new HashSet<>();
        referenced.addAll(imageRepository.findAllStorageKeys());
        referenced.addAll(documentRepository.findAllStorageKeys());
        List<StoredObject> files = fileStorage.list();
        Instant threshold = now.minus(properties.orphanGraceHours(), ChronoUnit.HOURS);
        int removed = 0;
        for (StoredObject file : files) {
            if (!isAppImageKey(file.key()) || referenced.contains(file.key())) {
                continue;
            }
            if (file.lastModified() == null || !file.lastModified().isBefore(threshold)) {
                continue;
            }
            try {
                fileStorage.delete(file.key());
                removed++;
            } catch (RuntimeException ex) {
                log.warn("孤儿图片删除失败（忽略，下次再试）: {} - {}", file.key(), ex.getMessage());
            }
        }
        return removed;
    }

    /** 只认服务端为图片生成的键：UUID + 图片扩展名；文档原始文件与临时文件都不匹配。 */
    static boolean isAppImageKey(String key) {
        if (key == null) {
            return false;
        }
        int dot = key.lastIndexOf('.');
        if (dot <= 0 || dot == key.length() - 1) {
            return false;
        }
        String extension = key.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!IMAGE_EXTENSIONS.contains(extension)) {
            return false;
        }
        try {
            UUID.fromString(key.substring(0, dot));
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
