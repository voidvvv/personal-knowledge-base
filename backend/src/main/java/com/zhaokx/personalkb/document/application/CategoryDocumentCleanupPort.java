package com.zhaokx.personalkb.document.application;

import java.util.List;
import java.util.UUID;

/**
 * 4.2/7.4：category 模块在 force 删除知识库时使用的清理接口
 * （document 模块提供，避免 category 直接依赖 document 内部实现）。
 */
public interface CategoryDocumentCleanupPort {

    /** 事务内调用：取该知识库下全部原始文件键（删除前收集）。 */
    List<String> findStorageKeys(UUID categoryId);

    /** 事务提交后调用：删除原始文件（尽力而为，幂等）。 */
    void deleteFiles(List<String> storageKeys);
}
