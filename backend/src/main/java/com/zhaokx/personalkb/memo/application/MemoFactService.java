package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.memo.domain.MemoFact;
import com.zhaokx.personalkb.memo.domain.MemoFactRepository;
import com.zhaokx.personalkb.memo.domain.MemoFactStatus;
import com.zhaokx.personalkb.memo.domain.MemoFactValueType;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 最小可用的事实版本写侧与查询侧（docs/05 §2.4）。
 *
 * <p>写入先按「知识库 + 对象 + 属性」拿事务级范围锁，再按业务生效时间关闭旧区间、追加新版本。
 * 已确认的单值属性由数据库排他约束拒绝重叠；服务层把冲突翻译成明确的 409。候选事实不生效，
 * 用户确认后才进入检索、当前值查询与历史查询。
 */
@Service
public class MemoFactService {

    private static final int MAX_KEY_CHARS = 200;
    private static final int MAX_VALUE_CHARS = 2000;

    private final MemoRepository memoRepository;
    private final MemoFactRepository factRepository;

    public MemoFactService(MemoRepository memoRepository, MemoFactRepository factRepository) {
        this.memoRepository = memoRepository;
        this.factRepository = factRepository;
    }

    @Transactional
    @SuppressWarnings("checkstyle:ParameterNumber")
    public MemoFact create(UUID memoId, String rawSubjectKey, String rawAttributeKey, String rawValueType,
            String rawValueText, Instant validFrom, Instant validUntil, Integer evidenceStart,
            Integer evidenceEnd, String evidenceText, boolean confirm) {
        MemoView memo = requireMemo(memoId);
        String subjectKey = requireKey(rawSubjectKey, "subjectKey");
        String attributeKey = requireKey(rawAttributeKey, "attributeKey");
        String valueText = requireValue(rawValueText);
        MemoFactValueType valueType = parseValueType(rawValueType);
        if (validFrom == null) {
            throw validation("validFrom", "事实必须有业务生效时间");
        }
        requireValidRange(validFrom, validUntil);
        int start = evidenceStart == null ? 0 : evidenceStart;

        // docs/05 §2.9 复审阻塞项 1：先拿与 purge/归档相同的事务级生命周期锁，锁后重读备忘，
        // 再拿事实键锁。锁顺序固定为「生命周期锁 → 事实键锁」，避免 purge 清空后事实又写回。
        memoRepository.lockScope(memo.categoryId());
        memo = requireWritableMemo(memoId);
        factRepository.lockScope(memo.categoryId(), subjectKey, attributeKey);
        // docs/05 §2.11：拿全锁后取一次数据库写入时刻，新事实与本次所有修订共用，
        // 不再把“事务开始时间(now())”和“锁后 Java 时刻”混在一个操作里。
        Instant operationTime = factRepository.currentDatabaseTime();
        int revision = memo.version();
        UUID factId = UUID.randomUUID();
        // 先以候选写入（不参与排他约束），关闭旧区间后再确认——否则 superseded_by 外键
        // 会指向还不存在的新版本，且新版本会与旧版本在排他约束上直接冲突。
        MemoFact fact = new MemoFact(factId, memoId, memo.categoryId(), subjectKey, attributeKey, valueType,
                valueText, validFrom, validUntil, operationTime, revision, start, evidenceEnd,
                evidenceText, MemoFactStatus.CANDIDATE, null, null, null);
        insertOrConflict(fact);
        if (confirm) {
            closeOverlaps(memo.categoryId(), subjectKey, attributeKey, validFrom, validUntil, factId,
                    operationTime);
            try {
                factRepository.confirm(factId, operationTime);
            } catch (DataIntegrityViolationException ex) {
                throw factConflict(ex);
            }
        }
        return factRepository.findById(factId).orElseThrow();
    }

    @Transactional
    public MemoFact update(UUID memoId, UUID factId, String rawValueType, String rawValueText,
            Instant validFrom, Instant validUntil, Integer evidenceStart, Integer evidenceEnd,
            String evidenceText, boolean confirm) {
        MemoView memo = requireMemo(memoId);
        MemoFact existing = requireFactOfMemo(memoId, factId);
        String valueText = requireValue(rawValueText);
        MemoFactValueType valueType = parseValueType(rawValueType);

        // 生命周期锁 → 事实键锁 → 锁后重读状态与区间，与 purge/归档完全同一把锁。
        memoRepository.lockScope(memo.categoryId());
        memo = requireWritableMemo(memoId);
        factRepository.lockScope(memo.categoryId(), existing.subjectKey(), existing.attributeKey());
        existing = requireFactOfMemo(memoId, factId);
        Instant operationTime = factRepository.currentDatabaseTime();
        if (existing.status() == MemoFactStatus.RETRACTED) {
            throw conflict("这条事实已经显式撤销，不能再修改；请新增一条事实");
        }
        Instant from = validFrom == null ? existing.validFrom() : validFrom;
        requireValidRange(from, validUntil);
        int start = evidenceStart == null ? existing.evidenceStart() : evidenceStart;

        if (existing.status() == MemoFactStatus.CANDIDATE) {
            factRepository.updateCandidate(factId, valueType, valueText, from, validUntil, start,
                    evidenceEnd, evidenceText);
            if (confirm) {
                closeOverlaps(memo.categoryId(), existing.subjectKey(), existing.attributeKey(),
                        from, validUntil, factId, operationTime);
                factRepository.confirm(factId, operationTime);
            }
            return factRepository.findById(factId).orElseThrow();
        }

        // 已确认事实的修改是「追加新版本」：按业务生效时间关闭旧区间，再插入新版本。
        if (from.isBefore(existing.validFrom())) {
            throw conflict("新版本的有效起点早于旧版本起点，无法按业务时间关闭旧区间");
        }
        UUID newFactId = UUID.randomUUID();
        MemoFact appended = new MemoFact(newFactId, memoId, memo.categoryId(), existing.subjectKey(),
                existing.attributeKey(), valueType, valueText, from, validUntil, operationTime,
                memo.version(), start, evidenceEnd, evidenceText, MemoFactStatus.CANDIDATE, null,
                null, null);
        insertOrConflict(appended);
        factRepository.close(factId, from, newFactId, operationTime);
        try {
            factRepository.confirm(newFactId, operationTime);
        } catch (DataIntegrityViolationException ex) {
            throw factConflict(ex);
        }
        return factRepository.findById(newFactId).orElseThrow();
    }

    @Transactional
    public MemoFact confirm(UUID memoId, UUID factId) {
        MemoView memo = requireMemo(memoId);
        MemoFact existing = requireFactOfMemo(memoId, factId);
        memoRepository.lockScope(memo.categoryId());
        memo = requireWritableMemo(memoId);
        factRepository.lockScope(memo.categoryId(), existing.subjectKey(), existing.attributeKey());
        existing = requireFactOfMemo(memoId, factId);
        Instant operationTime = factRepository.currentDatabaseTime();
        if (existing.status() != MemoFactStatus.CANDIDATE) {
            throw conflict("只有候选事实需要确认（当前状态 " + existing.status() + "）");
        }
        // 候选保留自己的创建时刻；确认与关闭旧区间都用本次操作时刻。
        closeOverlaps(memo.categoryId(), existing.subjectKey(), existing.attributeKey(),
                existing.validFrom(), existing.validUntil(), factId, operationTime);
        try {
            factRepository.confirm(factId, operationTime);
        } catch (DataIntegrityViolationException ex) {
            throw factConflict(ex);
        }
        return factRepository.findById(factId).orElseThrow();
    }

    @Transactional
    public MemoFact retract(UUID memoId, UUID factId) {
        MemoView memo = requireMemo(memoId);
        MemoFact existing = requireFactOfMemo(memoId, factId);
        memoRepository.lockScope(memo.categoryId());
        memo = requireWritableMemo(memoId);
        factRepository.lockScope(memo.categoryId(), existing.subjectKey(), existing.attributeKey());
        existing = requireFactOfMemo(memoId, factId);
        Instant operationTime = factRepository.currentDatabaseTime();
        if (existing.status() == MemoFactStatus.RETRACTED) {
            return existing;
        }
        factRepository.retract(factId, operationTime, operationTime);
        return factRepository.findById(factId).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<MemoFact> list(UUID memoId, Instant asOfValid, Instant asOfRecorded) {
        requireMemo(memoId);
        if (asOfValid == null && asOfRecorded == null) {
            return factRepository.findByDocument(memoId);
        }
        // docs/05 §2.9 复审阻塞项 4：asOfRecorded 可以单独给（只看记录时刻视角，不筛业务有效点）；
        // 与 asOfValid 同时给时两者都生效。记录时刻规则与 current/history 统一。
        return factRepository.findEffectiveByDocument(memoId, asOfValid, asOfRecorded);
    }

    /** 当前值：没有命中明确返回「缺少当前值」，不允许悄悄回退旧值（docs/05 §2.4）。 */
    @Transactional(readOnly = true)
    public MemoFact current(UUID categoryId, String subjectKey, String attributeKey,
            Instant asOfValid, Instant asOfRecorded) {
        requireCategory(categoryId);
        requireKey(subjectKey, "subjectKey");
        requireKey(attributeKey, "attributeKey");
        Instant validAt = asOfValid == null ? Instant.now() : asOfValid;
        return factRepository.findCurrent(categoryId, subjectKey, attributeKey, validAt, asOfRecorded)
                .orElseThrow(() -> new ApiException(ErrorCode.MEMO_CURRENT_VALUE_MISSING,
                        "缺少当前值：旧事实已失效，新值尚未确认或尚未生效"));
    }

    /** 历史查询：业务有效区间求交；补录的过去事实同样可见。 */
    @Transactional(readOnly = true)
    public List<MemoFact> history(UUID categoryId, String subjectKey, String attributeKey,
            Instant from, Instant until, Instant asOfRecorded) {
        requireCategory(categoryId);
        requireKey(subjectKey, "subjectKey");
        requireKey(attributeKey, "attributeKey");
        return factRepository.findHistory(categoryId, subjectKey, attributeKey, from, until, asOfRecorded);
    }

    /**
     * 按业务生效时间关闭可关闭的重叠区间；若已确认事实从新版本之后才开始（无法用
     * 「把旧区间截到新起点」表达），返回明确冲突，而不是让数据库报 500。
     */
    private void closeOverlaps(UUID categoryId, String subjectKey, String attributeKey,
            Instant from, Instant until, UUID newFactId, Instant operationTime) {
        var overlap = factRepository.findConfirmedOverlapping(categoryId, subjectKey, attributeKey, from, until);
        while (overlap.isPresent()) {
            MemoFact old = overlap.get();
            if (!old.validFrom().isBefore(from)) {
                throw conflict("同一对象同一属性在这段时间已有确认的事实，无法用追加版本关闭旧区间");
            }
            factRepository.close(old.id(), from, newFactId, operationTime);
            overlap = factRepository.findConfirmedOverlapping(categoryId, subjectKey, attributeKey, from, until);
        }
    }

    private void insertOrConflict(MemoFact fact) {
        try {
            factRepository.insert(fact);
        } catch (DataIntegrityViolationException ex) {
            throw factConflict(ex);
        }
    }

    private ApiException factConflict(DataIntegrityViolationException ex) {
        return new ApiException(ErrorCode.MEMO_FACT_CONFLICT,
                "同一对象同一属性的有效区间重叠，已拒绝写入；请先撤销或更正旧事实",
                List.of(new FieldError("validFrom", "区间与已确认事实重叠")));
    }

    private MemoView requireMemo(UUID memoId) {
        return memoRepository.findViewByDocumentId(memoId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "备忘不存在"));
    }

    private MemoView requireWritableMemo(UUID memoId) {
        MemoView memo = requireMemo(memoId);
        if (memo.isArchived() || memo.isPurged()) {
            throw new ApiException(ErrorCode.MEMO_ARCHIVE_CONFLICT, "这条备忘已归档或已清除正文，不能写事实");
        }
        return memo;
    }

    private MemoFact requireFactOfMemo(UUID memoId, UUID factId) {
        MemoFact fact = factRepository.findById(factId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "事实不存在"));
        if (!fact.documentId().equals(memoId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "事实不存在");
        }
        return fact;
    }

    private void requireCategory(UUID categoryId) {
        if (categoryId == null) {
            throw validation("categoryId", "categoryId 必填");
        }
    }

    private static String requireKey(String raw, String field) {
        if (raw == null || raw.strip().isEmpty() || raw.strip().length() > MAX_KEY_CHARS) {
            throw validation(field, field + " 必填且不超过 " + MAX_KEY_CHARS + " 个字符");
        }
        return raw.strip();
    }

    private static String requireValue(String raw) {
        if (raw == null || raw.strip().isEmpty() || raw.strip().length() > MAX_VALUE_CHARS) {
            throw validation("valueText", "valueText 必填且不超过 " + MAX_VALUE_CHARS + " 个字符");
        }
        return raw.strip();
    }

    private static MemoFactValueType parseValueType(String raw) {
        if (raw == null || raw.isBlank()) {
            return MemoFactValueType.TEXT;
        }
        try {
            return MemoFactValueType.valueOf(raw.strip());
        } catch (IllegalArgumentException ex) {
            throw validation("valueType", "valueType 只支持 TEXT/PHONE/NUMBER/DATE/BOOLEAN");
        }
    }

    private static void requireValidRange(Instant from, Instant until) {
        if (until != null && !from.isBefore(until)) {
            throw validation("validUntil", "生效时间必须早于有效期至");
        }
    }

    private static ApiException validation(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                List.of(new FieldError(field, message)));
    }

    private static ApiException conflict(String message) {
        return new ApiException(ErrorCode.MEMO_FACT_CONFLICT, message);
    }
}
