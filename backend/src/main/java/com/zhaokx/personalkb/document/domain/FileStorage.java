package com.zhaokx.personalkb.document.domain;

import java.time.Instant;
import java.util.List;

/**
 * 4.3 文件存储接口：本期只有本地目录实现（LocalFileStorage），为对象存储留路。
 * key 由服务端生成（{uuid}.{ext}），不含任何用户输入。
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
     * 受控列出存储目录里的文件（不递归、不跟随符号链接）；孤儿清扫用它，
     * 只拿 key 与最后修改时间，不读内容。目录读取失败抛 StorageException。
     */
    List<StoredObject> list();

    /** 存储目录里的一个普通文件。 */
    record StoredObject(String key, Instant lastModified) {
    }
}
