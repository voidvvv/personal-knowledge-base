package com.zhaokx.personalkb.document.domain;

import java.time.Instant;
import java.util.List;

/**
 * 4.3 文件存储接口：本地目录（LocalFileStorage）与通用 S3 兼容对象存储（S3FileStorage），
 * 由 {@code STORAGE_TYPE} 选择，调用方不感知实现。
 *
 * <p>key 由服务端生成（{@code {uuid}.{ext}}），不含任何用户输入；数据库里的历史键
 * 在两种后端下完全一致，对象存储前缀只在物理对象名上加，不回写数据库。
 */
public interface FileStorage {

    /** 保存文件字节，返回写入的字节数。目标已存在时覆盖。 */
    long store(String key, byte[] content);

    /** 读取文件字节；不存在或读取失败抛 StorageException。 */
    byte[] read(String key);

    /** 删除文件；文件不存在视为删除成功（幂等，force 删除清理依赖这一点）。 */
    void delete(String key);

    boolean exists(String key);

    /**
     * 受控列出存储里的文件（对象存储按分页拉全量）；孤儿清扫用它，
     * 只拿 key、最后修改时间与字节数，不读内容。目录/桶读取失败抛 StorageException。
     */
    List<StoredObject> list();

    /**
     * 后端可用空间（字节）。本地目录返回文件系统可用空间，供备忘图片落盘前检查；
     * 对象存储没有磁盘上限，返回 {@link Long#MAX_VALUE}。
     */
    default long usableSpace() {
        return Long.MAX_VALUE;
    }

    /** 后端标识，仅用于日志与排障，不含 endpoint/凭据等敏感信息。 */
    default String backendName() {
        return getClass().getSimpleName();
    }

    /** 存储里的一个对象/文件。 */
    record StoredObject(String key, Instant lastModified, long size) {
    }
}
