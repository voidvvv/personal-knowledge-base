package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.common.config.RagProperties;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatTurn;
import com.zhaokx.personalkb.memo.domain.MemoCandidate;
import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRecState;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoSuggestion;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionState;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionType;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 17.8 写入时整理建议的执行侧：读备忘与候选 → 调对话模型 → 逐项校验 → 按 version
 * 条件落结果。只写 organize 三列；建议未采纳前不改 kind/有效期/取代/事实。
 *
 * <p>失败：调用/超时最多重试一次，再失败或整个输出不可解析记 FAILED 并写日志；
 * 三项都不剩记 NO_SUGGESTION；都不影响备忘保存与检索（FR-L4）。
 * <p>旧任务：结果落库前在知识库锁内按 d.version/READY/PENDING 复核；编辑、重新发布、
 * 删除、重复任务都不会覆盖当前版本。
 */
@Service
public class MemoOrganizeService {

    private static final Logger log = LoggerFactory.getLogger(MemoOrganizeService.class);
    private static final int MAX_ATTEMPTS = 2;

    private final MemoProperties properties;
    private final RagProperties ragProperties;
    private final MemoRepository memoRepository;
    private final MemoOrganizeRepository organizeRepository;
    private final MemoImageRepository imageRepository;
    private final MemoOrganizeModelClient modelClient;
    private final TransactionTemplate transactionTemplate;

    public MemoOrganizeService(MemoProperties properties, RagProperties ragProperties,
            MemoRepository memoRepository, MemoOrganizeRepository organizeRepository,
            MemoImageRepository imageRepository, MemoOrganizeModelClient modelClient,
            TransactionTemplate transactionTemplate) {
        this.properties = properties;
        this.ragProperties = ragProperties;
        this.memoRepository = memoRepository;
        this.organizeRepository = organizeRepository;
        this.imageRepository = imageRepository;
        this.modelClient = modelClient;
        this.transactionTemplate = transactionTemplate;
    }

    /** 执行一条已排队的整理任务；任何失败都在这里收尾，不再向外抛。 */
    public void process(MemoOrganizeJob job) {
        MemoView view = memoRepository.findViewByDocumentId(job.documentId()).orElse(null);
        if (view == null) {
            return;
        }
        // 旧任务晚到：编辑/重新发布/删除之后版本号或状态变了，直接丢弃（不覆盖当前版本）。
        if (view.processingStatus() != DocumentStatus.READY || view.version() != job.version()) {
            log.info("备忘 {} 的整理任务已过期（版本 {}），丢弃", job.documentId(), job.version());
            return;
        }
        // OCR 重新识别不改 version，只推进已发布代号；晚到的旧发布代任务必须按代号丢弃。
        if (!organizeRepository.isPublishedRevision(job.documentId(), job.ingestRevision())) {
            log.info("备忘 {} 的整理任务已过期（发布代 {}），丢弃", job.documentId(), job.ingestRevision());
            return;
        }
        if (!properties.organizeEnabled()) {
            // 队列在开关关闭前已经排上了：不再调用模型，也不替用户处置既有建议。
            settleDisabled(job, view);
            return;
        }
        if (view.organizeStatus() != MemoOrganizeStatus.PENDING) {
            // 重复任务或结果已落库：不再覆盖。
            return;
        }
        try {
            organize(job, view);
        } catch (RuntimeException ex) {
            log.warn("备忘 {} 整理建议失败: {}", job.documentId(), MemoOrganizeModelClient.describe(ex));
            complete(job, view.categoryId(), MemoOrganizeStatus.FAILED, List.of());
        }
    }

    /** 队列满等入队失败：把状态从 PENDING 收尾成 FAILED，不影响备忘本身。 */
    public void markEnqueueFailed(MemoOrganizeJob job) {
        MemoView view = memoRepository.findViewByDocumentId(job.documentId()).orElse(null);
        if (view == null || view.version() != job.version()) {
            return;
        }
        complete(job, view.categoryId(), MemoOrganizeStatus.FAILED, List.of());
    }

    private void organize(MemoOrganizeJob job, MemoView view) {
        Instant now = Instant.now();
        List<MemoCandidate> candidates = loadCandidates(view, now);
        Map<UUID, String> candidateContents = new LinkedHashMap<>();
        for (MemoCandidate candidate : candidates) {
            candidateContents.put(candidate.memoId(),
                    candidate.content() == null ? "" : candidate.content());
        }
        String content = view.content() == null ? "" : view.content();
        // 17.8.2 图片识别文字：M6 识别完成后重新向量化会再次触发整理，这里按当下
        // DONE 的图片文字喂给模型；按条开关关着时不喂（图内容不参与检索/整理）。
        String imageText = imageTextOf(view);
        ChatRequest request = new ChatRequest(MemoOrganizePrompt.systemPrompt(now),
                List.of(new ChatTurn(ChatTurn.Role.USER,
                        MemoOrganizePrompt.userMessage(content, imageText, candidates))));

        MemoSuggestionCodec.Output output = callWithRetry(request, view, candidateContents, content);
        if (output == null) {
            complete(job, view.categoryId(), MemoOrganizeStatus.FAILED, List.of());
            return;
        }
        if (output.suggestions().isEmpty()) {
            complete(job, view.categoryId(), MemoOrganizeStatus.NO_SUGGESTION, List.of());
            return;
        }
        complete(job, view.categoryId(), MemoOrganizeStatus.SUCCEEDED, output.suggestions());
    }

    /**
     * 17.8.3：调用失败或超时最多重试一次；整个输出不是 JSON 对象同样按失败重试一次。
     * 逐项校验不过只丢那一项（codec 已做），不触发重试。
     */
    private MemoSuggestionCodec.Output callWithRetry(ChatRequest request, MemoView view,
            Map<UUID, String> candidateContents, String content) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            String raw;
            try {
                raw = modelClient.complete(request, properties.organizeTimeoutSeconds());
            } catch (RuntimeException ex) {
                log.warn("备忘 {} 整理建议调用失败（第 {} 次）: {}", view.id(), attempt,
                        MemoOrganizeModelClient.describe(ex));
                sleepBeforeRetry(attempt);
                continue;
            }
            MemoSuggestionCodec.Output output = MemoSuggestionCodec.parseModelOutput(
                    raw, view.id(), candidateContents, view.recordedAt(), content);
            if (output.wholeValid()) {
                return output;
            }
            log.warn("备忘 {} 整理建议输出不是 JSON 对象（第 {} 次）", view.id(), attempt);
            sleepBeforeRetry(attempt);
        }
        return null;
    }

    /** 两次之间短退避；最后一次不再睡。 */
    private void sleepBeforeRetry(int attempt) {
        if (attempt >= MAX_ATTEMPTS) {
            return;
        }
        try {
            TimeUnit.MILLISECONDS.sleep(200L);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** 17.8.2 / 17.9.2：已识别的图片文字，按 seq 拼接；开关关着或没有文字时 null。 */
    private String imageTextOf(MemoView view) {
        if (!view.imageRecognitionEnabled()) {
            return null;
        }
        List<String> texts = imageRepository.findByDocumentId(view.id()).stream()
                .filter(image -> image.recState() == MemoImageRecState.DONE)
                .map(MemoImage::recText)
                .filter(text -> text != null && !text.isBlank())
                .toList();
        return texts.isEmpty() ? null : String.join("\n", texts);
    }

    private List<MemoCandidate> loadCandidates(MemoView view, Instant now) {
        Optional<double[]> vector = organizeRepository.findRepresentativeVector(view.id());
        if (vector.isEmpty() || vector.get().length == 0) {
            // 纯图片备忘还没有向量（M6 识别后会重新向量化再触发），没有候选可给。
            return List.of();
        }
        List<MemoCandidate> candidates = organizeRepository.findCandidates(view.categoryId(), view.id(),
                vector.get(), ragProperties.memoMinSimilarity(), properties.organizeSimilarCount(), now);
        return candidates == null ? List.of() : new ArrayList<>(candidates);
    }

    /** 开关关闭时收尾排队中的任务：不调用模型、不改任何建议项的 state。 */
    private void settleDisabled(MemoOrganizeJob job, MemoView view) {
        List<MemoSuggestion> existing = MemoSuggestionCodec.deserialize(view.organizeSuggestions());
        MemoOrganizeStatus status = existing.isEmpty()
                ? MemoOrganizeStatus.NONE : MemoOrganizeStatus.SUCCEEDED;
        complete(job, view.categoryId(), status, existing);
    }

    /**
     * 落结果。在知识库锁内按当下数据复核（与编辑共用同一把锁），再走条件 UPDATE；
     * 版本已变 / 已删除 / 不是 PENDING 时写不进去，绝不覆盖当前版本。
     */
    private void complete(MemoOrganizeJob job, UUID categoryId, MemoOrganizeStatus status,
            List<MemoSuggestion> suggestions) {
        try {
            transactionTemplate.executeWithoutResult(transaction -> {
                memoRepository.lockScope(categoryId);
                // 同 version 的 OCR 重跑不能丢掉用户已采纳/忽略的决定：旧任务结果也已失效，
                // 新任务只替换尚未处理的 PENDING 项。
                List<MemoSuggestion> existing = organizeRepository.findSuggestions(job.documentId())
                        .map(MemoSuggestionCodec::deserialize)
                        .orElse(List.of());
                String suggestionsJson = MemoSuggestionCodec.serialize(mergeHandled(existing, suggestions));
                boolean saved = organizeRepository.saveResult(job.documentId(), job.version(),
                        job.ingestRevision(), status, suggestionsJson, Instant.now());
                if (!saved) {
                    log.info("备忘 {} 的整理结果未落库：版本/发布代已变、已删除或任务重复", job.documentId());
                }
            });
        } catch (RuntimeException ex) {
            log.warn("备忘 {} 整理结果落库失败: {}", job.documentId(), MemoOrganizeModelClient.describe(ex));
        }
    }

    /**
     * 合并用户已处理项与本次新建议：ADOPTED/IGNORED 原样保留（按 type 只保留一份），
     * 未被用户处理的类型才使用本次结果。这样 OCR 重跑、旧任务晚到都不会覆盖用户决定。
     */
    private static List<MemoSuggestion> mergeHandled(List<MemoSuggestion> existing,
            List<MemoSuggestion> incoming) {
        Map<MemoSuggestionType, MemoSuggestion> byType = new EnumMap<>(MemoSuggestionType.class);
        for (MemoSuggestion suggestion : existing) {
            if (suggestion.state() == MemoSuggestionState.ADOPTED
                    || suggestion.state() == MemoSuggestionState.IGNORED) {
                byType.put(suggestion.type(), suggestion);
            }
        }
        for (MemoSuggestion suggestion : incoming) {
            byType.putIfAbsent(suggestion.type(), suggestion);
        }
        List<MemoSuggestion> merged = new ArrayList<>(byType.size());
        for (MemoSuggestionType type : MemoSuggestionType.values()) {
            MemoSuggestion suggestion = byType.get(type);
            if (suggestion != null) {
                merged.add(suggestion);
            }
        }
        return merged;
    }
}
