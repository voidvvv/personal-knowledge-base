package com.zhaokx.personalkb.category.application;

import com.zhaokx.personalkb.category.domain.Category;
import com.zhaokx.personalkb.category.domain.CategoryEmbeddingRepository;
import com.zhaokx.personalkb.category.domain.CategoryRepository;
import com.zhaokx.personalkb.category.domain.CategoryUpdate;
import com.zhaokx.personalkb.category.domain.CategoryUsage;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.common.util.SqlLikeEscaper;
import com.zhaokx.personalkb.document.application.CategoryDocumentCleanupPort;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 7.4 知识库类型业务逻辑。事务边界在 application 层（12.2）。
 * 16.10：描述必填（空白即校验失败，上限 200 不变）；创建/修改在事务提交后向量化描述
 * 并写入 kb_category_embedding（embed 失败：创建不回滚、修改删旧向量行，均记 warning）。
 * force 删除：先清理备忘，再级联；原始文件在事务提交后经 document 模块的清理接口删除。
 */
@Service
public class CategoryService {

    public static final int NAME_MAX_LENGTH = 50;
    public static final int DESCRIPTION_MAX_LENGTH = 200;
    private static final Logger log = LoggerFactory.getLogger(CategoryService.class);
    private static final String VALIDATION_MESSAGE = "请求参数不合法";
    private static final String VERSION_CONFLICT_MESSAGE = "该知识库已被修改，请刷新后重试";
    private static final String DUPLICATE_PREFIX = "知识库名称“";

    private final CategoryRepository repository;
    private final CategoryDocumentCleanupPort documentCleanupPort;
    private final EmbeddingGateway embeddingGateway;
    private final CategoryEmbeddingRepository embeddingRepository;

    public CategoryService(CategoryRepository repository,
            CategoryDocumentCleanupPort documentCleanupPort,
            EmbeddingGateway embeddingGateway,
            CategoryEmbeddingRepository embeddingRepository) {
        this.repository = repository;
        this.documentCleanupPort = documentCleanupPort;
        this.embeddingGateway = embeddingGateway;
        this.embeddingRepository = embeddingRepository;
    }

    @Transactional
    public Category create(String rawName, String rawDescription) {
        validateFields(rawName, rawDescription);
        var name = rawName.trim();
        var description = rawDescription.trim();
        if (repository.existsByName(name)) {
            throw new ApiException(ErrorCode.CATEGORY_NAME_DUPLICATE, DUPLICATE_PREFIX + name + "”已存在");
        }
        var id = UUID.randomUUID();
        repository.insert(new Category(id, name, description, 0, 0, 0, 0, 0, null, null));
        embedAfterCommit(id, description, false);
        return repository.findById(id).orElseThrow(() -> new IllegalStateException("创建后读取知识库失败: " + id));
    }

    @Transactional(readOnly = true)
    public Category get(UUID id) {
        return repository.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "知识库不存在"));
    }

    @Transactional(readOnly = true)
    public PageResponse<Category> list(int page, int limit, String keyword) {
        var pattern = searchPattern(keyword);
        var items = repository.findPage(pattern, (page - 1) * limit, limit);
        var total = repository.countBySearchPattern(pattern);
        return new PageResponse<>(items, total, page, limit);
    }

    private static String searchPattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return "%" + SqlLikeEscaper.escape(keyword.trim()) + "%";
    }

    @Transactional
    public Category update(UUID id, String rawName, String rawDescription, Integer requestVersion) {
        validateFields(rawName, rawDescription);
        var current = get(id);
        if (requestVersion != null && requestVersion != current.version()) {
            throw new ApiException(ErrorCode.CATEGORY_VERSION_CONFLICT, VERSION_CONFLICT_MESSAGE);
        }
        var name = rawName.trim();
        var description = rawDescription.trim();
        if (!name.equals(current.name()) && repository.existsByName(name)) {
            throw new ApiException(ErrorCode.CATEGORY_NAME_DUPLICATE, DUPLICATE_PREFIX + name + "”已存在");
        }
        // A2：UPDATE 带 version 条件（乐观锁核心），数据库端判定并发冲突
        boolean updated = repository.update(new CategoryUpdate(id, name, description, current.version()));
        if (!updated) {
            throw new ApiException(ErrorCode.CATEGORY_VERSION_CONFLICT, VERSION_CONFLICT_MESSAGE);
        }
        embedAfterCommit(id, description, true);
        return get(id);
    }

    @Transactional
    public void delete(UUID id, boolean force) {
        documentCleanupPort.lockCategory(id);
        var category = get(id);
        List<String> storageKeys = List.of();
        if (force) {
            storageKeys = documentCleanupPort.prepareCategoryDeletion(id);
        } else {
            var usage = repository.usageOf(id);
            if (usage.isNotEmpty()) {
                throw new ApiException(ErrorCode.CATEGORY_NOT_EMPTY, notEmptyMessage(usage));
            }
        }
        repository.deleteById(category.id());
        deleteFilesAfterCommit(storageKeys);
    }

    private void deleteFilesAfterCommit(List<String> storageKeys) {
        if (storageKeys.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    documentCleanupPort.deleteFiles(storageKeys);
                }
            });
        } else {
            documentCleanupPort.deleteFiles(storageKeys);
        }
    }

    private static String notEmptyMessage(CategoryUsage usage) {
        // 17.10 第 9 行：确认文案同时给出文档数与备忘数
        return "该知识库包含 " + usage.documentCount() + " 个文档、"
                + usage.memoCount() + " 条备忘、"
                + usage.sessionCount() + " 个会话，无法直接删除；确认后将连同这些内容一起删除";
    }

    /**
     * 16.10：描述必填——空白即校验失败（不再归一化为 null），错误进 details。
     * 首尾空白裁剪（M1 评审 B，与名称一致）：长度上限 200 按裁剪后长度计，入库与向量化
     * 都用裁剪后的文本（create/update 里的 description 即裁剪后的值）。
     * 名称与描述两条规则独立检查，问题一次性全量上报。
     */
    private static void validateFields(String name, String description) {
        List<FieldError> problems = new ArrayList<>();
        var trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            problems.add(new FieldError("name", "名称不能为空"));
        } else if (trimmed.length() > NAME_MAX_LENGTH) {
            problems.add(new FieldError("name", "名称长度必须在 1 到 50 之间"));
        }
        if (description == null || description.isBlank()) {
            problems.add(new FieldError("description", "描述不能为空"));
        } else if (description.trim().length() > DESCRIPTION_MAX_LENGTH) {
            problems.add(new FieldError("description", "描述长度不能超过 200"));
        }
        if (!problems.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE, problems);
        }
    }

    /**
     * 16.10：事务提交后同步向量化描述并写行（与 deleteFilesAfterCommit 同一手法）。
     * deleteOnFailure=true 用于修改：embed 失败删掉旧向量行，保持"有向量行 ⇔ 当前描述已向量化"。
     */
    private void embedAfterCommit(UUID categoryId, String description, boolean deleteOnFailure) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    embedNow(categoryId, description, deleteOnFailure);
                }
            });
        } else {
            embedNow(categoryId, description, deleteOnFailure);
        }
    }

    /** 实际向量化与写行；失败时记 warning（不中断），修改语义下补偿删除旧向量行。 */
    private void embedNow(UUID categoryId, String description, boolean deleteOnFailure) {
        try {
            var batch = embeddingGateway.embed(List.of(description));
            embeddingRepository.upsert(categoryId, batch.vectors().getFirst(), batch.model());
        } catch (Exception ex) {
            log.warn("知识库 {} 描述向量化失败：{}。该库暂不参与自动匹配，修改描述后重试即补上",
                    categoryId, ex.getMessage());
            if (deleteOnFailure) {
                deleteEmbeddingRowQuietly(categoryId);
            }
        }
    }

    /** 修改失败路径的补偿删除；删除也失败时只记 warning（启动巡检会兜底）。 */
    private void deleteEmbeddingRowQuietly(UUID categoryId) {
        try {
            embeddingRepository.deleteByCategoryId(categoryId);
        } catch (Exception ex) {
            log.warn("知识库 {} 旧描述向量行删除失败：{}（启动巡检会兜底）", categoryId, ex.getMessage());
        }
    }
}
