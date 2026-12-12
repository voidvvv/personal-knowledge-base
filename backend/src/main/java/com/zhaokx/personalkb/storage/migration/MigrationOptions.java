package com.zhaokx.personalkb.storage.migration;

import java.util.Set;
import java.nio.file.Path;

/**
 * 一次迁移/校验的参数。references 为数据库引用的逻辑存储键集合；
 * null 表示未提供引用清单（copy 模式会拒绝执行，避免上传无关文件）。
 */
public record MigrationOptions(
        boolean dryRun,
        boolean includeUnreferenced,
        boolean failOnConflict,
        Set<String> references,
        Path manifestPath,
        String sourceLabel,
        String targetLabel) {
}
