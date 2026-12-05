package com.zhaokx.personalkb.category.application;

import com.zhaokx.personalkb.category.domain.Category;
import com.zhaokx.personalkb.category.domain.CategoryRepository;
import com.zhaokx.personalkb.category.domain.CategoryUpdate;
import com.zhaokx.personalkb.category.domain.CategoryUsage;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.common.util.SqlLikeEscaper;
import com.zhaokx.personalkb.document.application.CategoryDocumentCleanupPort;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
/**
 * 7.4 知识库类型业务逻辑。事务边界在 application 层（12.2）。
 * 校验规则：名称去首尾空白后 1-50 字符且全局唯一；描述可选、最长 200。
 * force 删除：级联删除由外键完成；原始文件在事务提交后经 document 模块的
 * 清理接口删除（尽力而为，失败只记日志）。
 */
@Service
public class CategoryService {

    public static final int NAME_MAX_LENGTH = 50;
    public static final int DESCRIPTION_MAX_LENGTH = 200;
    private static final String VALIDATION_MESSAGE = "请求参数不合法";
    private static final String VERSION_CONFLICT_MESSAGE = "该知识库已被修改，请刷新后重试";

    private final CategoryRepository repository;
    private final CategoryDocumentCleanupPort documentCleanupPort;

    public CategoryService(CategoryRepository repository, CategoryDocumentCleanupPort documentCleanupPort) {
        this.repository = repository;
        this.documentCleanupPort = documentCleanupPort;
    }

    @Transactional
    public Category create(String rawName, String rawDescription) {
        validateFields(rawName, rawDescription);
        var name = rawName.trim();
        var description = normalizeDescription(rawDescription);
        if (repository.existsByName(name)) {
            throw new ApiException(ErrorCode.CATEGORY_NAME_DUPLICATE, DUPLICATE_PREFIX + name + "”已存在");
        }
        var id = UUID.randomUUID();
        repository.insert(new Category(id, name, description, 0, 0, 0, 0, null, null));
        return repository.findById(id).orElseThrow(() -> new IllegalStateException("创建后读取知识库失败: " + id));
    }
    private static final String DUPLICATE_PREFIX = "知识库名称“";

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
        var description = normalizeDescription(rawDescription);
        if (!name.equals(current.name()) && repository.existsByName(name)) {
            throw new ApiException(ErrorCode.CATEGORY_NAME_DUPLICATE, DUPLICATE_PREFIX + name + "”已存在");
        }
        // A2：UPDATE 带 version 条件（乐观锁核心），数据库端判定并发冲突
        boolean updated = repository.update(new CategoryUpdate(id, name, description, current.version()));
        if (!updated) {
            throw new ApiException(ErrorCode.CATEGORY_VERSION_CONFLICT, VERSION_CONFLICT_MESSAGE);
        }
        return get(id);
    }

    @Transactional
    public void delete(UUID id, boolean force) {
        var category = get(id);
        List<String> storageKeys = List.of();
        if (force) {
            storageKeys = documentCleanupPort.findStorageKeys(id);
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
        return "该知识库包含 " + usage.documentCount() + " 个文档、"
                + usage.sessionCount() + " 个会话，无法直接删除；确认后将连同这些内容一起删除";
    }

    private static void validateFields(String name, String description) {
        List<FieldError> problems = new ArrayList<>();
        var trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            problems.add(new FieldError("name", "名称不能为空"));
        } else if (trimmed.length() > NAME_MAX_LENGTH) {
            problems.add(new FieldError("name", "名称长度必须在 1 到 50 之间"));
        }
        if (description != null && description.length() > DESCRIPTION_MAX_LENGTH) {
            problems.add(new FieldError("description", "描述长度不能超过 200"));
        }
        if (!problems.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE, problems);
        }
    }

    private static String normalizeDescription(String description) {
        return description == null || description.isBlank() ? null : description;
    }
}
