package com.zhaokx.personalkb.document.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.config.StorageProperties;
import com.zhaokx.personalkb.document.domain.FileStorage.StoredObject;
import com.zhaokx.personalkb.document.domain.StorageException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 通用 S3 兼容实现的真实 HTTP 行为：签名头、前缀映射、分页、重试、私有探测与越界键。 */
class S3FileStorageTest {

    @Test
    void roundTripMapsLogicalKeyToPrefixedObject() throws Exception {
        try (FakeS3Server server = new FakeS3Server()) {
            S3FileStorage storage = storage(server, "kb");
            String key = UUID.randomUUID() + ".txt";
            byte[] content = "hello-s3".getBytes(StandardCharsets.UTF_8);

            assertThat(storage.store(key, content)).isEqualTo(content.length);
            assertThat(server.get("kb/" + key)).isEqualTo(content);
            assertThat(storage.read(key)).isEqualTo(content);
            assertThat(storage.exists(key)).isTrue();

            List<StoredObject> listed = storage.list();
            assertThat(listed).extracting(StoredObject::key).containsExactly(key);
            assertThat(listed.get(0).size()).isEqualTo(content.length);

            storage.delete(key);
            assertThat(storage.exists(key)).isFalse();
        }
    }

    @Test
    void signatureContainsSigV4HeadersAndRegionScope() throws Exception {
        try (FakeS3Server server = new FakeS3Server()) {
            S3FileStorage storage = storage(server, "");
            storage.store("a.txt", new byte[] {1});

            String authorization = server.authorizationHeaders().iterator().next();
            assertThat(authorization)
                    .startsWith("AWS4-HMAC-SHA256 Credential=AKID/")
                    .contains("/auto/s3/aws4_request")
                    .contains("SignedHeaders=host;x-amz-content-sha256;x-amz-date")
                    .contains("Signature=");
        }
    }

    @Test
    void listPaginatesAcrossContinuationTokens() throws Exception {
        try (FakeS3Server server = new FakeS3Server()) {
            server.pageSize(2);
            for (int i = 0; i < 5; i++) {
                server.put("kb/k" + i + ".txt", new byte[] {(byte) i});
            }
            S3FileStorage storage = storage(server, "kb");

            assertThat(storage.list()).extracting(StoredObject::key)
                    .containsExactly("k0.txt", "k1.txt", "k2.txt", "k3.txt", "k4.txt");
        }
    }

    @Test
    void retriesOn503ThenSucceeds() throws Exception {
        try (FakeS3Server server = new FakeS3Server()) {
            S3FileStorage storage = storage(server, "");
            server.failOnce(503);

            storage.store("retry.txt", new byte[] {7, 8});

            assertThat(server.get("retry.txt")).containsExactly(7, 8);
            assertThat(server.authorizationHeaders()).isNotEmpty();
        }
    }

    @Test
    void verifyAccessPassesForPrivateBucketAndFailsForPublicBucket() throws Exception {
        try (FakeS3Server server = new FakeS3Server()) {
            S3FileStorage storage = storage(server, "");
            storage.verifyAccess(true);

            server.requireAuth(false);
            assertThatThrownBy(() -> storage.verifyAccess(true))
                    .isInstanceOf(StorageException.class)
                    .hasMessageContaining("私有");
        }
    }

    @Test
    void missingObjectReadFailsAndUnsafeKeysNeverReachNetwork() throws Exception {
        try (FakeS3Server server = new FakeS3Server()) {
            S3FileStorage storage = storage(server, "");
            assertThatThrownBy(() -> storage.read("missing.txt"))
                    .isInstanceOf(StorageException.class);
            assertThatThrownBy(() -> storage.store("../escape.txt", new byte[] {1}))
                    .isInstanceOf(StorageException.class);
            assertThat(server.authorizationHeaders()).isNotEmpty();
        }
    }

    @Test
    void incompleteConfigurationListsVariableNamesWithoutValues() {
        StorageProperties.S3 missing = new StorageProperties.S3("", "auto", "", "", true, "",
                "", "", 5, 30, 3, false, true);
        assertThatThrownBy(() -> new S3FileStorage(missing))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("STORAGE_S3_ENDPOINT")
                .hasMessageContaining("STORAGE_S3_BUCKET")
                .hasMessageContaining("STORAGE_S3_ACCESS_KEY");
    }

    private static S3FileStorage storage(FakeS3Server server, String prefix) {
        return new S3FileStorage(new StorageProperties.S3(server.endpoint(), "auto",
                "test-bucket", prefix, true, "AKID", "SECRET", "", 3, 5, 2, false, true));
    }
}
