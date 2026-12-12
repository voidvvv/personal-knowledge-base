package com.zhaokx.personalkb.document.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 存储键安全边界与逻辑键/对象键换算。 */
class StorageKeyTest {

    @Test
    void acceptsServerGeneratedKeysAndNestedKeys() {
        assertThat(StorageKey.isSafeKey("069309ac-3a87-4228-87bb-971152e8abec.jpg")).isTrue();
        assertThat(StorageKey.isSafeKey("folder/sub/a.txt")).isTrue();
        assertThat(StorageKey.requireValid("a.txt")).isEqualTo("a.txt");
    }

    @Test
    void rejectsTraversalAbsoluteBackslashControlAndBlank() {
        assertThat(StorageKey.isSafeKey(null)).isFalse();
        assertThat(StorageKey.isSafeKey(" ")).isFalse();
        assertThat(StorageKey.isSafeKey("/etc/passwd")).isFalse();
        assertThat(StorageKey.isSafeKey("a\\b.txt")).isFalse();
        assertThat(StorageKey.isSafeKey("../x")).isFalse();
        assertThat(StorageKey.isSafeKey("a/../b")).isFalse();
        assertThat(StorageKey.isSafeKey("a//b")).isFalse();
        assertThat(StorageKey.isSafeKey("a\u0000b")).isFalse();
        assertThat(StorageKey.isSafeKey("a\nb")).isFalse();
        assertThatThrownBy(() -> StorageKey.requireValid("../x"))
                .isInstanceOf(StorageException.class);
    }

    @Test
    void prefixNormalizationAndBoundary() {
        assertThat(StorageKey.normalizePrefix(null)).isEmpty();
        assertThat(StorageKey.normalizePrefix(" /kb/uploads/ ")).isEqualTo("kb/uploads");
        assertThatThrownBy(() -> StorageKey.normalizePrefix("a/../b"))
                .isInstanceOf(StorageException.class);

        assertThat(StorageKey.toObjectKey("kb", "a.txt")).isEqualTo("kb/a.txt");
        assertThat(StorageKey.toObjectKey("", "a.txt")).isEqualTo("a.txt");
        assertThat(StorageKey.fromObjectKey("kb", "kb/a.txt")).isEqualTo("a.txt");
        assertThat(StorageKey.fromObjectKey("", "a.txt")).isEqualTo("a.txt");
        assertThatThrownBy(() -> StorageKey.fromObjectKey("kb", "other/a.txt"))
                .isInstanceOf(StorageException.class);
    }
}
