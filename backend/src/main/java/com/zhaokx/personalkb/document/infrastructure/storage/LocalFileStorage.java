package com.zhaokx.personalkb.document.infrastructure.storage;

import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.StorageException;
import com.zhaokx.personalkb.document.domain.StorageKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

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

    @Override
    public long usableSpace() {
        try {
            return Files.getFileStore(baseDir).getUsableSpace();
        } catch (IOException ex) {
            throw new StorageException("无法检查存储空间: " + baseDir, ex);
        }
    }

    @Override
    public String backendName() {
        return "local";
    }

    /**
     * 20.5 孤儿清扫的受控目录扫描：只看目录第一层、只认普通文件（不跟随符号链接），
     * 返回文件名（即存储键）、最后修改时间与字节数。临时文件也在列表里，由调用方按后缀跳过。
     */
    @Override
    public List<StoredObject> list() {
        try (Stream<Path> entries = Files.list(baseDir)) {
            return entries
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .map(LocalFileStorage::toStoredObject)
                    .sorted(Comparator.comparing(StoredObject::key))
                    .toList();
        } catch (IOException ex) {
            throw new StorageException("存储目录读取失败: " + baseDir, ex);
        }
    }

    private static StoredObject toStoredObject(Path path) {
        try {
            FileTime modified = Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS);
            long size = Files.size(path);
            return new StoredObject(path.getFileName().toString(), modified.toInstant(), size);
        } catch (IOException ex) {
            throw new StorageException("文件属性读取失败: " + path.getFileName(), ex);
        }
    }

    private Path resolve(String key) {
        StorageKey.requireValid(key);
        Path resolved = baseDir.resolve(key).normalize();
        if (!resolved.startsWith(baseDir) || resolved.equals(baseDir)) {
            throw new StorageException("存储键越界: " + key);
        }
        return resolved;
    }
}
