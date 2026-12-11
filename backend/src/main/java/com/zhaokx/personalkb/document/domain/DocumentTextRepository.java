package com.zhaokx.personalkb.document.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * 解析全文（kb_document_text）仓储。
 */
public interface DocumentTextRepository {

    /** 非备忘来源的早期写入（保持既有行为）。 */
    void upsert(UUID documentId, String content);

    /**
     * docs/05 §2.9 复审阻塞项 1：备忘解析文本并入受认领检查保护的原子发布事务。
     * 只有文档仍处于该认领状态（PROCESSING、attempts、ingest_revision 都匹配）且未清除时才写；
     * 调用方应在同一事务里先 heartbeat 拿到文档行锁，再调用本方法，最后 markReady。
     * 返回是否写入（false 表示认领已失效 / 已清除，调用方应中止发布）。
     */
    boolean upsertForClaim(DocumentRepository.Claim claim, String content);

    Optional<String> findContentByDocumentId(UUID documentId);
}
