package com.zhaokx.personalkb.document.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.common.util.SqlLikeEscaper;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentQuery;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentSort;
import com.zhaokx.personalkb.document.domain.DocumentTextRepository;
import com.zhaokx.personalkb.document.domain.FileStorage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 7.5 查询：列表、详情、全文、切片分页、向量、相似切片。
 * 相似切片需要 SET LOCAL（6.5），因此方法持有只读事务。
 */
@Service
public class DocumentQueryService {

    public static final int MAX_IDS = 50;

    private final DocumentRepository documentRepository;
    private final ChunkRepository chunkRepository;
    private final DocumentTextRepository documentTextRepository;
    private final FileStorage fileStorage;

    public DocumentQueryService(DocumentRepository documentRepository, ChunkRepository chunkRepository,
            DocumentTextRepository documentTextRepository, FileStorage fileStorage) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.documentTextRepository = documentTextRepository;
        this.fileStorage = fileStorage;
    }

    @Transactional(readOnly = true)
    public Document requireDocument(UUID id) {
        return documentRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "文档不存在"));
    }

    @Transactional(readOnly = true)
    public PageResponse<Document> list(DocumentQuery query, DocumentSort sort, int page, int limit) {
        var items = documentRepository.findByFilters(query, sort, (page - 1) * limit, limit);
        long total = documentRepository.countByFilters(query);
        return new PageResponse<>(items, total, page, limit);
    }

    @Transactional(readOnly = true)
    public Map<UUID, String> categoryNamesOf(Set<UUID> categoryIds) {
        if (categoryIds.isEmpty()) {
            return Map.of();
        }
        return new HashMap<>(documentRepository.findCategoryNames(categoryIds));
    }

    @Transactional(readOnly = true)
    public String textOf(UUID documentId) {
        requireDocument(documentId);
        return documentTextRepository.findContentByDocumentId(documentId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "文档尚未解析完成"));
    }

    @Transactional(readOnly = true)
    public PageResponse<Chunk> chunks(UUID documentId, String keyword, int page, int limit) {
        requireDocument(documentId);
        String pattern = contentPattern(keyword);
        var items = chunkRepository.findByDocument(documentId, pattern, (page - 1) * limit, limit);
        long total = chunkRepository.countByDocument(documentId, pattern);
        return new PageResponse<>(items, total, page, limit);
    }

    @Transactional(readOnly = true)
    public double[] vectorOf(UUID chunkId) {
        requireChunk(chunkId);
        return chunkRepository.loadVector(chunkId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "切片向量不存在"));
    }

    /**
     * 17.10 第 2 行 相似切片：默认带有效性条件；includeInvalid=true 时无效备忘也返回
     * 并带备忘状态信息。不套阈值、不做备忘限额、不做时间解析。
     */
    @Transactional(readOnly = true)
    public List<ChunkRepository.SimilarChunk> similarOf(UUID chunkId, int limit, boolean includeInvalid) {
        Chunk chunk = requireChunk(chunkId);
        return chunkRepository.searchSimilar(chunk.categoryId(), chunkRepository.loadVector(chunkId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "切片向量不存在")),
                chunkId, limit, includeInvalid, java.time.Instant.now());
    }

    /** 原始文件字节（7.5 下载端点，排障与测试用）。 */
    @Transactional(readOnly = true)
    public byte[] fileOf(Document document) {
        if (document.storageKey() == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "该文档没有原始文件");
        }
        try {
            byte[] bytes = fileStorage.read(document.storageKey());
            Document current = requireDocument(document.id());
            if (!document.storageKey().equals(current.storageKey()) || !current.categoryId().equals(document.categoryId())) {
                throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "下载期间文档发生变化，请重新下载");
            }
            return bytes;
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.STORAGE_ERROR, "文件存储读写失败，请检查存储目录");
        }
    }

    private Chunk requireChunk(UUID chunkId) {
        return chunkRepository.findById(chunkId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "切片不存在"));
    }

    /** 切片元数据（向量端点取模型名用）。 */
    @Transactional(readOnly = true)
    public Chunk chunkOf(UUID chunkId) {
        return requireChunk(chunkId);
    }

    private static String contentPattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return "%" + SqlLikeEscaper.escape(keyword.trim()) + "%";
    }
}
