package com.zhaokx.personalkb.storage.migration;

import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.FileStorage.StoredObject;
import com.zhaokx.personalkb.document.domain.StorageKey;
import com.zhaokx.personalkb.storage.migration.MigrationReport.Action;
import com.zhaokx.personalkb.storage.migration.MigrationReport.Item;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 本地 ↔ 对象存储的实际迁移/校验/回滚/反向同步。
 *
 * <p>安全边界：只处理数据库引用清单里的键（或显式 include-unreferenced）；目标已存在且内容
 * 不同的对象一律不覆盖；写入后逐项回读 SHA256；回滚只删本清单里标记为已复制、且当前内容
 * 仍与清单一致的键；源端文件永不删除。
 */
public final class StorageMigrationService {

    public MigrationReport dryRun(FileStorage source, FileStorage target,
            MigrationOptions options) {
        return copyInternal(source, target, options, true);
    }

    public MigrationReport copy(FileStorage source, FileStorage target,
            MigrationOptions options) {
        return copyInternal(source, target, options, false);
    }

    private MigrationReport copyInternal(FileStorage source, FileStorage target,
            MigrationOptions options, boolean dryRun) {
        if (!dryRun && options.references() == null && !options.includeUnreferenced()) {
            throw new IllegalArgumentException(
                    "copy 模式必须提供数据库引用清单（--reference-file 或 --db-references），"
                            + "或显式 --include-unreferenced 才允许上传全部文件");
        }
        List<Item> items = new ArrayList<>();
        for (StoredObject object : source.list()) {
            items.add(copyObject(source, target, object.key(), options, dryRun));
        }
        MigrationReport report = new MigrationReport(dryRun ? "dry-run" : "copy",
                options.sourceLabel(), options.targetLabel(), items);
        MigrationManifest.write(options.manifestPath(), report);
        return report;
    }

    private Item copyObject(FileStorage source, FileStorage target, String key,
            MigrationOptions options, boolean dryRun) {
        if (!StorageKey.isSafeKey(key)) {
            return new Item(key, "", 0L, Action.FAILED, "非法存储键，跳过");
        }
        if (!shouldProcess(key, options)) {
            return new Item(key, "", 0L, Action.SKIPPED_UNREFERENCED, "数据库未引用，不上传");
        }
        byte[] content;
        try {
            content = source.read(key);
        } catch (RuntimeException ex) {
            return new Item(key, "", 0L, Action.FAILED, failure("读取源", ex));
        }
        String sha = MigrationDigest.sha256Hex(content);
        try {
            if (target.exists(key)) {
                return compareExisting(target, key, sha, content.length);
            }
        } catch (RuntimeException ex) {
            return new Item(key, sha, content.length, Action.FAILED, failure("探测目标", ex));
        }
        if (dryRun) {
            return new Item(key, sha, content.length, Action.PLANNED, "dry-run：未写入");
        }
        return writeAndVerify(target, key, content, sha);
    }

    private Item compareExisting(FileStorage target, String key, String expectedSha, long size) {
        byte[] existing;
        try {
            existing = target.read(key);
        } catch (RuntimeException ex) {
            return new Item(key, expectedSha, size, Action.FAILED, failure("读取目标", ex));
        }
        if (expectedSha.equals(MigrationDigest.sha256Hex(existing))) {
            return new Item(key, expectedSha, size, Action.ALREADY_PRESENT, "目标已存在且内容一致");
        }
        return new Item(key, expectedSha, size, Action.CONFLICT, "目标已存在但内容不同，未覆盖");
    }

    private Item writeAndVerify(FileStorage target, String key, byte[] content, String sha) {
        try {
            target.store(key, content);
            byte[] readBack = target.read(key);
            if (!sha.equals(MigrationDigest.sha256Hex(readBack))) {
                return new Item(key, sha, content.length, Action.MISMATCH, "写入后回读 SHA256 不一致");
            }
            return new Item(key, sha, content.length, Action.COPIED, "已写入并回读校验");
        } catch (RuntimeException ex) {
            return new Item(key, sha, content.length, Action.FAILED, failure("写入目标", ex));
        }
    }

    /** 增量复核：源清单里的每个引用键都必须在目标存在且 SHA256 一致。 */
    public MigrationReport verify(FileStorage source, FileStorage target,
            MigrationOptions options) {
        List<Item> items = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (StoredObject object : source.list()) {
            seen.add(object.key());
            if (!shouldProcess(object.key(), options)) {
                items.add(new Item(object.key(), "", object.size(), Action.SKIPPED_UNREFERENCED,
                        "数据库未引用"));
                continue;
            }
            items.add(verifyObject(source, target, object.key()));
        }
        if (options.references() != null) {
            for (String reference : options.references()) {
                if (!seen.contains(reference) && !hasMissing(items, reference)) {
                    items.add(new Item(reference, "", 0L, Action.MISSING,
                            "数据库引用但源存储里没有该文件"));
                }
            }
        }
        MigrationReport report = new MigrationReport("verify", options.sourceLabel(),
                options.targetLabel(), items);
        MigrationManifest.write(options.manifestPath(), report);
        return report;
    }

    private Item verifyObject(FileStorage source, FileStorage target, String key) {
        if (!StorageKey.isSafeKey(key)) {
            return new Item(key, "", 0L, Action.FAILED, "非法存储键");
        }
        byte[] content;
        try {
            content = source.read(key);
        } catch (RuntimeException ex) {
            return new Item(key, "", 0L, Action.FAILED, failure("读取源", ex));
        }
        String sha = MigrationDigest.sha256Hex(content);
        try {
            if (!target.exists(key)) {
                return new Item(key, sha, content.length, Action.MISSING, "目标缺失");
            }
            byte[] targetContent = target.read(key);
            if (sha.equals(MigrationDigest.sha256Hex(targetContent))) {
                return new Item(key, sha, content.length, Action.ALREADY_PRESENT, "SHA256 一致");
            }
            return new Item(key, sha, content.length, Action.MISMATCH, "目标 SHA256 不一致");
        } catch (RuntimeException ex) {
            return new Item(key, sha, content.length, Action.FAILED, failure("校验目标", ex));
        }
    }

    /** 反向同步：对象存储里新增、且本地没有的文件回写到本地；本地已有不同内容不覆盖。 */
    public MigrationReport reverseSync(FileStorage remote, FileStorage local,
            MigrationOptions options) {
        if (options.references() == null && !options.includeUnreferenced()) {
            throw new IllegalArgumentException(
                    "reverse-sync 必须提供数据库引用清单（--reference-file 或 --db-references），"
                            + "或显式 --include-unreferenced 才允许把桶内全部对象拉回本地");
        }
        List<Item> items = new ArrayList<>();
        for (StoredObject object : remote.list()) {
            items.add(reverseOne(remote, local, object.key(), options));
        }
        MigrationReport report = new MigrationReport("reverse-sync", options.sourceLabel(),
                options.targetLabel(), items);
        MigrationManifest.write(options.manifestPath(), report);
        return report;
    }

    private Item reverseOne(FileStorage remote, FileStorage local, String key,
            MigrationOptions options) {
        if (!StorageKey.isSafeKey(key)) {
            return new Item(key, "", 0L, Action.FAILED, "非法存储键");
        }
        if (!shouldProcess(key, options)) {
            return new Item(key, "", 0L, Action.SKIPPED_UNREFERENCED, "数据库未引用，不回写");
        }
        byte[] content;
        try {
            if (local.exists(key)) {
                byte[] existing = local.read(key);
                String existingSha = MigrationDigest.sha256Hex(existing);
                byte[] remoteContent = remote.read(key);
                if (existingSha.equals(MigrationDigest.sha256Hex(remoteContent))) {
                    return new Item(key, existingSha, existing.length, Action.ALREADY_PRESENT,
                            "本地已存在且一致");
                }
                return new Item(key, existingSha, existing.length, Action.CONFLICT,
                        "本地已存在但内容不同，未覆盖");
            }
            if (options.dryRun()) {
                content = remote.read(key);
                return new Item(key, MigrationDigest.sha256Hex(content), content.length,
                        Action.PLANNED, "dry-run：未回写");
            }
            content = remote.read(key);
        } catch (RuntimeException ex) {
            return new Item(key, "", 0L, Action.FAILED, failure("读取对象存储", ex));
        }
        String sha = MigrationDigest.sha256Hex(content);
        try {
            local.store(key, content);
            byte[] readBack = local.read(key);
            if (!sha.equals(MigrationDigest.sha256Hex(readBack))) {
                return new Item(key, sha, content.length, Action.MISMATCH, "回写后回读 SHA256 不一致");
            }
            return new Item(key, sha, content.length, Action.RESTORED, "已回写本地并校验");
        } catch (RuntimeException ex) {
            return new Item(key, sha, content.length, Action.FAILED, failure("回写本地", ex));
        }
    }

    /**
     * 回滚：只删除清单里标记为 COPIED、且目标当前 SHA256 仍与清单一致的键；
     * 目标缺失或内容已变一律跳过，绝不删源端。
     */
    public MigrationReport rollback(FileStorage target, Path manifestPath, String targetLabel) {
        List<MigrationManifest.Entry> entries = MigrationManifest.read(manifestPath);
        List<Item> items = new ArrayList<>();
        for (MigrationManifest.Entry entry : entries) {
            items.add(rollbackOne(target, entry));
        }
        return new MigrationReport("rollback", "manifest=" + manifestPath, targetLabel, items);
    }

    private Item rollbackOne(FileStorage target, MigrationManifest.Entry entry) {
        if (entry.action() != Action.COPIED) {
            return new Item(entry.key(), entry.sha256(), entry.size(), Action.ROLLBACK_SKIPPED,
                    "清单里不是已复制项，不删除");
        }
        try {
            if (!target.exists(entry.key())) {
                return new Item(entry.key(), entry.sha256(), entry.size(), Action.ROLLBACK_SKIPPED,
                        "目标已不存在");
            }
            byte[] current = target.read(entry.key());
            if (!entry.sha256().equals(MigrationDigest.sha256Hex(current))) {
                return new Item(entry.key(), entry.sha256(), entry.size(), Action.ROLLBACK_SKIPPED,
                        "目标内容已变化，不删除");
            }
            target.delete(entry.key());
            return new Item(entry.key(), entry.sha256(), entry.size(), Action.DELETED,
                    "已按清单删除目标对象");
        } catch (RuntimeException ex) {
            return new Item(entry.key(), entry.sha256(), entry.size(), Action.FAILED,
                    failure("回滚删除", ex));
        }
    }

    private static boolean shouldProcess(String key, MigrationOptions options) {
        return options.references() == null || options.references().contains(key)
                || options.includeUnreferenced();
    }

    private static boolean hasMissing(List<Item> items, String key) {
        return items.stream().anyMatch(item -> item.key().equals(key)
                && item.action() == Action.MISSING);
    }

    /** 失败详情只用异常类型，避免把 endpoint/凭据带进日志与清单。 */
    private static String failure(String step, RuntimeException ex) {
        return step + "失败（" + ex.getClass().getSimpleName() + "）";
    }
}
