package com.zhaokx.personalkb.common.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 本地存储目录可用性检查。
 *
 * <p>优先用 {@link Files#isWritable(Path)}；在某些受限 ACL / 沙箱环境里 access 检查会误报
 * 不可写但实际可创建文件，因此再补一次「真建一个临时文件再删」的功能探测，避免误判导致
 * 启动校验或状态接口错误地报告存储不可用。
 */
public final class StorageDirectories {

    private StorageDirectories() {
    }

    public static boolean isWritable(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException ex) {
            return false;
        }
        if (Files.isWritable(dir)) {
            return true;
        }
        try {
            Path probe = Files.createTempFile(dir, ".kb-write-probe-", ".tmp");
            Files.deleteIfExists(probe);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }
}
