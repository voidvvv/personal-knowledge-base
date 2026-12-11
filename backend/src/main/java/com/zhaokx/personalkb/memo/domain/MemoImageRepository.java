package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 备忘图片仓储（20.5 kb_memo_image）。实现放 infrastructure（JdbcClient），
 * 事务由 application 层持有（12.2）。按备忘编号的作用域读写：路径里给一个
 * 不属于这条备忘的图片编号，查不到就 404。
 *
 * <p>V19 起带识别队列的认领/完成条件更新。所有「结果能不能写入」的判断都用
 * 一条条件 UPDATE 完成（rec_claim_token 是凭据），不在 Java 里先查后写：
 * 删除、人工改文字、关闭开关与识别完成并发时只有一方成功。
 */
public interface MemoImageRepository {

    void insert(MemoImage image);

    /** 一条备忘的全部图片，按 seq 升序（20.5：seq 从 1 起）。 */
    List<MemoImage> findByDocumentId(UUID documentId);

    /** 多条备忘的图片（列表页批量装配，按 document_id、seq 排序）。 */
    List<MemoImage> findByDocumentIds(Collection<UUID> documentIds);

    /** 作用域查找：图片编号必须属于这条备忘，否则 empty（接口层转 404）。 */
    Optional<MemoImage> findByImageId(UUID documentId, UUID imageId);

    /** 一条备忘当前的图片张数（追加时按"已有 + 这次"一起算上限，20.5）。 */
    int countByDocumentId(UUID documentId);

    /** 删除一行（连文件一起删的文件删除由应用层在提交后尽力而为）。返回 false 表示行不存在。 */
    boolean deleteById(UUID documentId, UUID imageId);

    // ---------- 里程碑六：识别队列 ----------

    /**
     * 认领一张待识别图片：PENDING → PROCESSING，记下认领凭据与时刻、尝试次数加一。
     * 条件里带 rec_next_retry_at（到点才可认领），并发调用只有一个能成功。
     */
    boolean claimForRecognition(UUID imageId, UUID claimToken, Instant now);

    /**
     * 识别成功落库：只有仍是这次认领（PROCESSING + 同一凭据）才把文字写进去。
     * 图片被删、被人工改文字、被开关关闭时条件不满足，返回 false（迟到结果直接丢弃）。
     */
    boolean completeRecognition(UUID imageId, UUID claimToken, String recText, Instant now);

    /** 识别失败落库：同 {@link #completeRecognition} 的凭据守卫；写入失败原因与下次可重试时刻。 */
    boolean failRecognition(UUID imageId, UUID claimToken, String recError, Instant now,
            Instant nextRetryAt);

    /**
     * 人工改识别文字（17.9.3）：状态置已识别、标记改过、清失败原因与认领凭据。
     * 在途识别结果因此失效（凭据被清掉）。返回 false 表示图片不存在或不属于这条备忘。
     */
    boolean updateRecognizedText(UUID documentId, UUID imageId, String recText, Instant now);

    /** 巡检：把认领超过时限仍是 PROCESSING 的图片重置为 PENDING，返回重置张数。 */
    int resetStaleRecognition(Instant claimedBefore, Instant now);

    /** 关掉按条开关：PENDING/PROCESSING/FAILED 置 DISABLED 并清认领（已识别的文字保留）。 */
    int disableUnfinishedForDocument(UUID documentId, Instant now);

    /** 重新打开按条开关：DISABLED 置回 PENDING，等识别队列处理。 */
    int enableDisabledForDocument(UUID documentId, Instant now);

    /**
     * 手动重试（17.9.3）：只把失败的和卡在识别中超过时限的图片置回 PENDING；
     * 已识别的与正常在途的不动。返回置回张数。
     */
    int retryFailedOrStuckForDocument(UUID documentId, Instant stuckBefore, Instant now);

    /** 一条备忘当前可执行识别的图片（PENDING 且已到重试时刻），按 seq 升序。 */
    List<MemoImage> findReadyForRecognition(UUID documentId, Instant now);

    /** 有待识别图片的备忘编号（启动恢复与巡检用），最多 limit 条，按文档编号稳定排序。 */
    List<UUID> findDocumentIdsWithPendingRecognition(int limit);

    /** 孤儿清扫的引用集合：全部图片存储键。 */
    List<String> findAllStorageKeys();
}
