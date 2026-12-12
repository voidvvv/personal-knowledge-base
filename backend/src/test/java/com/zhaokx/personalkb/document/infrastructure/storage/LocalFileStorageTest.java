package com.zhaokx.personalkb.document.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.document.domain.FileStorage.StoredObject;
import com.zhaokx.personalkb.document.domain.StorageException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 本地目录实现：读写删、幂等删除、列表元数据、空间检查与越界键拒绝。 */
class LocalFileStorageTest {

    @Test
    void storeReadExistsDeleteRoundTrip(@TempDir Path dir) {
        LocalFileStorage storage = new LocalFileStorage(dir);
        String key = UUID.randomUUID() + ".txt";
        byte[] content = "hello".getBytes(StandardCharsets.UTF_8);

        assertThat(storage.store(key, content)).isEqualTo(content.length);
        assertThat(storage.exists(key)).isTrue();
        assertThat(storage.read(key)).isEqualTo(content);
        assertThat(storage.usableSpace()).isPositive();

        storage.delete(key);
        storage.delete(key);
        assertThat(storage.exists(key)).isFalse();
    }

    @Test
    void listReturnsKeysModifiedTimeAndSizeSortedAndSkipsDirectories(@TempDir Path dir)
            throws Exception {
        LocalFileStorage storage = new LocalFileStorage(dir);
        storage.store("b.txt", new byte[] {1, 2});
        storage.store("a.txt", new byte[] {1, 2, 3});
        Files.createDirectory(dir.resolve("nested"));

        List<StoredObject> objects = storage.list();

        assertThat(objects).extracting(StoredObject::key).containsExactly("a.txt", "b.txt");
        assertThat(objects.get(0).size()).isEqualTo(3L);
        assertThat(objects.get(0).lastModified()).isNotNull();
    }

    @Test
    void traversalKeysRejected(@TempDir Path dir) {
        LocalFileStorage storage = new LocalFileStorage(dir);
        assertThatThrownBy(() -> storage.store("../escape.txt", new byte[] {1}))
                .isInstanceOf(StorageException.class);
        assertThatThrownBy(() -> storage.read("/abs.txt"))
                .isInstanceOf(StorageException.class);
        assertThatThrownBy(() -> storage.exists("a/../b.txt"))
                .isInstanceOf(StorageException.class);
    }

    @Test
    void overwritingExistingKeyReplacesContent(@TempDir Path dir) {
        LocalFileStorage storage = new LocalFileStorage(dir);
        storage.store("a.txt", new byte[] {1});
        storage.store("a.txt", new byte[] {2, 3});
        assertThat(storage.read("a.txt")).containsExactly(2, 3);
    }
}
