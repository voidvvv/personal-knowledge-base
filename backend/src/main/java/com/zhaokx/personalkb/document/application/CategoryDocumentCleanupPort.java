package com.zhaokx.personalkb.document.application;

import java.util.List;
import java.util.UUID;

/**
 * 4.2/7.4：category 模块在 force 删除知识库时使用的清理接口
 * （document 模块提供，避免 category 直接依赖 document 内部实现）。
 */
public interface CategoryDocumentCleanupPort {

    /** 事务内调用：先与该知识库的文档创建和备忘写入串行化。 */
    void lockCategory(UUID categoryId);

    /** 事务内调用：清理备忘并收集普通文档的原始文件键。 */
    List<String> prepareCategoryDeletion(UUID categoryId);

    /** 事务提交后调用：删除原始文件（尽力而为，幂等）。 */
    void deleteFiles(List<String> storageKeys);
}
