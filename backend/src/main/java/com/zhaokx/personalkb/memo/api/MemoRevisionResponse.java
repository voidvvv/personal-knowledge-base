package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.memo.domain.MemoRevision;
import java.time.Instant;
import java.util.UUID;

/** docs/05 §2.3：编辑修订快照的响应项。revisionNo 是修订自身的独立标识（不是业务版本号）。 */
public record MemoRevisionResponse(
        UUID id,
        long revisionNo,
        UUID documentId,
        int version,
        String content,
        String kind,
        Instant validFrom,
        Instant validUntil,
        String changeType,
        String changeNote,
        Instant createdAt) {

    public static MemoRevisionResponse from(MemoRevision revision) {
        return new MemoRevisionResponse(revision.id(), revision.revisionNo(), revision.documentId(),
                revision.version(), revision.content(),
                revision.kind() == null ? null : revision.kind().name(),
                revision.validFrom(), revision.validUntil(), revision.changeType(),
                revision.changeNote(), revision.createdAt());
    }
}
