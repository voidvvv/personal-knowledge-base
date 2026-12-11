package com.zhaokx.personalkb.document.infrastructure.storage;

import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.StorageException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 4.3 本地目录文件存储：目录由 STORAGE_LOCAL_DIR 决定（默认 ./data/uploads），
 * key 由服务端生成，读写都限制在目录内。
 */
public class LocalFileStorage implements FileStorage {

    private final Path baseDir;

    public LocalFileStorage(Path baseDir) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.baseDir);
        } catch (IOException ex) {
            throw new StorageException("存储目录不可创建: " + baseDir, ex);
        }
    }

    @Override
    public long store(String key, byte[] content) {
        Path target = resolve(key);
        Path temp = null;
        try {
            temp = Files.createTempFile(baseDir, "upload-", ".tmp");
            Files.write(temp, content);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return content.length;
        } catch (IOException ex) {
            // 20.5：落盘失败时删掉写了一半的文件（临时文件即半截文件）
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException cleanupFailure) {
                    ex.addSuppressed(cleanupFailure);
                }
            }
            throw new StorageException("文件写入失败: " + key, ex);
        }
    }

    @Override
    public byte[] read(String key) {
        Path target = resolve(key);
        try {
            return Files.readAllBytes(target);
        } catch (IOException ex) {
            throw new StorageException("文件读取失败: " + key, ex);
        }
    }

    @Override
    public void delete(String key) {
        Path target = resolve(key);
        try {
            Files.deleteIfExists(target);
        } catch (IOException ex) {
            throw new StorageException("文件删除失败: " + key, ex);
        }
    }

    @Override
    public boolean exists(String key) {
        return Files.exists(resolve(key));
    }

    private Path resolve(String key) {
        if (key == null || key.isBlank()) {
            throw new StorageException("存储键为空");
        }
        Path resolved = baseDir.resolve(key).normalize();
        if (!resolved.startsWith(baseDir)) {
            throw new StorageException("存储键越界: " + key);
        }
        return resolved;
    }
}
