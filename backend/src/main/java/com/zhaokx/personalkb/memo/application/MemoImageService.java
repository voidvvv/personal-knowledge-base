package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.common.config.StorageProperties;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.StorageException;
import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRecState;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 20.5 备忘图片：追加、删除（连文件尽力删）、读取（字节与 Content-Type），
 * 以及备忘对象 images 数组的装配。文件经 FileStorage 现有实现落盘（同一存储），
 * 存储键由服务端生成 {uuid}.{ext}，不含用户输入；落盘前检查可用空间（STORAGE_FULL），
 * 落盘失败删掉半截文件并返回 STORAGE_ERROR。图片的增删不核对也不递增版本号（20.5）。
 */
@Service
public class MemoImageService {

    private static final Logger log = LoggerFactory.getLogger(MemoImageService.class);

    private final MemoRepository memoRepository;
    private final MemoImageRepository imageRepository;
    private final FileStorage fileStorage;
    private final MemoImageValidator imageValidator;
    private final MemoProperties memoProperties;
    private final Path storageDir;

    public MemoImageService(MemoRepository memoRepository, MemoImageRepository imageRepository,
            FileStorage fileStorage, MemoImageValidator imageValidator,
            MemoProperties memoProperties, StorageProperties storageProperties) {
        this.memoRepository = memoRepository;
        this.imageRepository = imageRepository;
        this.fileStorage = fileStorage;
        this.imageValidator = imageValidator;
        this.memoProperties = memoProperties;
        this.storageDir = Path.of(storageProperties.localDir()).toAbsolutePath().normalize();
    }

    // ---------- 读侧（备忘对象 images 数组的装配） ----------

    /** 详情/单条响应的 images 数组，按 seq 升序。 */
    @Transactional(readOnly = true)
    public List<MemoImage> imagesOf(UUID documentId) {
        return imageRepository.findByDocumentId(documentId);
    }

    /** 列表页批量装配：按备忘编号分组的 images（不查的编号给空数组）。 */
    @Transactional(readOnly = true)
    public Map<UUID, List<MemoImage>> imagesOfDocuments(Collection<UUID> documentIds) {
        List<MemoImage> images = imageRepository.findByDocumentIds(documentIds);
        Map<UUID, List<MemoImage>> grouped = images.stream()
                .collect(Collectors.groupingBy(MemoImage::documentId));
        return documentIds.stream()
                .collect(Collectors.toUnmodifiableMap(Function.identity(),
                        id -> grouped.getOrDefault(id, List.of())));
    }

    /** 单条图片的行记录（读取接口先核对归属，再取字节）。 */
    @Transactional(readOnly = true)
    public MemoImage imageOf(UUID memoId, UUID imageId) {
        requireMemo(memoId);
        return imageRepository.findByImageId(memoId, imageId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "图片不存在"));
    }

    /** 这条备忘现在有没有图片（修改接口空正文放行的依据：17.4.1「规则同保存」）。 */
    public boolean hasImages(UUID documentId) {
        return imageRepository.countByDocumentId(documentId) > 0;
    }

    /** 读取接口的字节：行核对归属后经 FileStorage 读出；读不到按 STORAGE_ERROR 返回。 */
    public ReadImage readImage(UUID memoId, UUID imageId) {
        MemoImage image = imageOf(memoId, imageId);
        try {
            return new ReadImage(image.mimeType(), fileStorage.read(image.storageKey()));
        } catch (StorageException ex) {
            log.warn("备忘 {} 的图片 {} 文件读取失败: {}", memoId, imageId, ex.getMessage());
            throw new ApiException(ErrorCode.STORAGE_ERROR, "图片文件读取失败，请检查存储目录");
        }
    }

    // ---------- 写侧 ----------

    /**
     * 20.5 追加图片：一次可追加多张。校验（类型/单张大小）→ 张数上限（已有 + 这次一起算）
     * → 落盘前空间检查 → 落盘 → 写行（seq 接着已有图片排）。提交时就能发现的问题直接拒绝，
     * 不建记录、不留半截文件（事务回滚时清理本轮已落盘的文件）。
     */
    @Transactional
    public MemoView appendImages(UUID memoId, List<NewMemoImage> images) {
        if (images == null || images.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "至少需要 1 张图片");
        }
        MemoView memo = requireMemo(memoId);
        memoRepository.lockScope(memo.categoryId());
        memo = requireMemo(memoId);
        int existingCount = imageRepository.countByDocumentId(memoId);
        if (existingCount + images.size() > memoProperties.maxImagesPerMemo()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new FieldError("images", "一条备忘最多 "
                            + memoProperties.maxImagesPerMemo() + " 张图片")));
        }
        List<MemoImageValidator.ValidatedImage> validated = images.stream()
                .map(image -> imageValidator.validate(image.content()))
                .toList();

        List<String> storedKeys = new ArrayList<>();
        registerRollbackCleanup(storedKeys);
        int seq = existingCount;
        for (int i = 0; i < validated.size(); i++) {
            MemoImageValidator.ValidatedImage candidate = validated.get(i);
            requireFreeSpace();
            String storageKey = UUID.randomUUID() + "." + candidate.extension();
            storeFile(storageKey, candidate, images.get(i).content(), storedKeys);
            seq = seq + 1;
            imageRepository.insert(new MemoImage(UUID.randomUUID(), memoId, seq, storageKey,
                    candidate.mimeType(), candidate.byteSize(), MemoImageRecState.PENDING,
                    null, false, null, null, null));
        }
        return requireMemo(memoId);
    }

    /**
     * 20.5 删除一张图片：行删除 + 文件连着删（提交后尽力而为，失败只记 warning，
     * 不报错也不回滚，与原始文件的口径一致）。
     */
    @Transactional
    public MemoView removeImage(UUID memoId, UUID imageId) {
        MemoView memo = requireMemo(memoId);
        memoRepository.lockScope(memo.categoryId());
        MemoImage image = imageRepository.findByImageId(memoId, imageId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "图片不存在"));
        if (!imageRepository.deleteById(memoId, imageId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "图片不存在");
        }
        deleteFileAfterCommit(image.storageKey());
        return requireMemo(memoId);
    }

    /**
     * 20.5 删一条备忘：在删除的同一个事务里先查出这条全部图片的存储键，
     * 提交以后按键尽力删除文件（调用方仍是删除事务本身，逻辑不改）。
     * 必须在备忘行物理删除之前调用（行随文档行级联删除，之后键就查不到了）。
     */
    public void collectKeysAndDeleteFilesAfterCommit(UUID documentId) {
        List<String> storageKeys = imageRepository.findByDocumentId(documentId).stream()
                .map(MemoImage::storageKey)
                .toList();
        for (String storageKey : storageKeys) {
            deleteFileAfterCommit(storageKey);
        }
    }

    // ---------- 内部 ----------

    private MemoView requireMemo(UUID id) {
        return memoRepository.findViewByDocumentId(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "备忘不存在"));
    }

    /** 20.5：落盘前检查可用空间，低于下限拒绝（STORAGE_FULL 507）。每张图片落盘前各查一次。 */
    private void requireFreeSpace() {
        try {
            FileStore store = Files.getFileStore(storageDir);
            if (store.getUsableSpace() < memoProperties.imageMinFreeBytes()) {
                throw new ApiException(ErrorCode.STORAGE_FULL, "服务器存储空间不足");
            }
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.STORAGE_ERROR, "无法检查存储空间，请检查存储目录");
        }
    }

    private void storeFile(String storageKey, MemoImageValidator.ValidatedImage candidate,
            byte[] content, List<String> storedKeys) {
        try {
            fileStorage.store(storageKey, content);
            storedKeys.add(storageKey);
        } catch (StorageException ex) {
            // 落盘失败：半截文件已在 LocalFileStorage 内部删掉；这里返回 STORAGE_ERROR 并记 warning
            log.warn("备忘图片落盘失败 storageKey={}: {}", storageKey, ex.getMessage());
            throw new ApiException(ErrorCode.STORAGE_ERROR, "文件存储读写失败，请检查存储目录");
        }
    }

    /** 追加途中任何一步失败（含提交失败）：本轮已落盘的文件尽力清掉，避免孤儿文件。 */
    private void registerRollbackCleanup(List<String> storedKeys) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                for (String key : storedKeys) {
                    try {
                        fileStorage.delete(key);
                    } catch (RuntimeException ex) {
                        log.warn("事务回滚后清理备忘图片失败 storageKey={}", key, ex);
                    }
                }
            }
        });
    }

    /** 20.5：提交以后按键尽力删除文件；失败不报错、不回滚，记 warning（与原始文件同口径）。 */
    private void deleteFileAfterCommit(String storageKey) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteFileQuietly(storageKey);
                }
            });
        } else {
            deleteFileQuietly(storageKey);
        }
    }

    private void deleteFileQuietly(String storageKey) {
        try {
            fileStorage.delete(storageKey);
        } catch (RuntimeException ex) {
            log.warn("删除备忘图片文件失败（忽略）: {} - {}", storageKey, ex.getMessage());
        }
    }

    /** 追加图片的入参：控制器从 multipart 部件转换（字节在边界读出）。 */
    public record NewMemoImage(byte[] content) {
    }

    /** 读取图片的结果：Content-Type 与字节。 */
    public record ReadImage(String mimeType, byte[] content) {
    }
}
