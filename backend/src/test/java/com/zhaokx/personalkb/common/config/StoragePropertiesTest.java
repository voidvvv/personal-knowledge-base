package com.zhaokx.personalkb.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/** 存储类型、S3 参数范围、前缀规整与密钥脱敏。 */
class StoragePropertiesTest {

    @Test
    void defaultsToLocalDirectoryAndKeepsLegacyConstructor() {
        StorageProperties legacy = new StorageProperties("local", "./data/uploads", null);
        assertThat(legacy.type()).isEqualTo("local");
        assertThat(legacy.isS3()).isFalse();
        assertThat(legacy.s3().pathStyle()).isTrue();

        StorageProperties empty = new StorageProperties(null, null, null);
        assertThat(empty.type()).isEqualTo("local");
        assertThat(empty.localDir()).isEqualTo("./data/uploads");
    }

    @Test
    void s3TypeIsNormalized() {
        StorageProperties properties = new StorageProperties(" S3 ", "./x", s3("", "", ""));
        assertThat(properties.type()).isEqualTo("s3");
        assertThat(properties.isS3()).isTrue();
    }

    @Test
    void unknownTypeRejected() {
        assertThatThrownBy(() -> new StorageProperties("ftp", "./x", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STORAGE_TYPE");
    }

    @Test
    void prefixIsNormalizedAndTraversalRejected() {
        assertThat(s3("e", "b", "/kb/uploads/").prefix()).isEqualTo("kb/uploads");
        assertThat(s3("e", "b", "").prefix()).isEmpty();
        assertThatThrownBy(() -> s3("e", "b", "../escape"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STORAGE_S3_PREFIX");
    }

    @Test
    void numericRangesValidated() {
        assertThatThrownBy(() -> new StorageProperties.S3(
                "https://e", "auto", "b", "", true, "a", "s", "", 0, 30, 3, false, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STORAGE_S3_CONNECT_TIMEOUT_SECONDS");
        assertThatThrownBy(() -> new StorageProperties.S3(
                "https://e", "auto", "b", "", true, "a", "s", "", 5, 0, 3, false, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STORAGE_S3_REQUEST_TIMEOUT_SECONDS");
        assertThatThrownBy(() -> new StorageProperties.S3(
                "https://e", "auto", "b", "", true, "a", "s", "", 5, 30, 11, false, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STORAGE_S3_MAX_RETRIES");
    }

    @Test
    void toStringMasksCredentials() {
        StorageProperties.S3 config = new StorageProperties.S3(
                "https://acct.r2.cloudflarestorage.com", "auto", "bucket", "kb", true,
                "AKIASECRETACCESS", "very-secret-key", "session-token-value", 5, 30, 3, false, true);
        assertThat(config.toString())
                .doesNotContain("AKIASECRETACCESS", "very-secret-key", "session-token-value")
                .contains("bucket", "***");
    }

    @Test
    void springBinderBindsNestedS3Configuration() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("app.storage.type", "s3")
                .withProperty("app.storage.local-dir", "./data/uploads")
                .withProperty("app.storage.s3.endpoint", "https://acct.r2.cloudflarestorage.com")
                .withProperty("app.storage.s3.region", "auto")
                .withProperty("app.storage.s3.bucket", "kb-bucket")
                .withProperty("app.storage.s3.prefix", "/kb/uploads/")
                .withProperty("app.storage.s3.path-style", "true")
                .withProperty("app.storage.s3.access-key", "AK")
                .withProperty("app.storage.s3.secret-key", "SK")
                .withProperty("app.storage.s3.connect-timeout-seconds", "7")
                .withProperty("app.storage.s3.request-timeout-seconds", "40")
                .withProperty("app.storage.s3.max-retries", "4")
                .withProperty("app.storage.s3.verify-on-startup", "true")
                .withProperty("app.storage.s3.require-private", "true");

        StorageProperties properties = Binder.get(environment)
                .bind("app.storage", StorageProperties.class)
                .orElseThrow(IllegalStateException::new);

        assertThat(properties.type()).isEqualTo("s3");
        assertThat(properties.localDir()).isEqualTo("./data/uploads");
        assertThat(properties.s3().bucket()).isEqualTo("kb-bucket");
        assertThat(properties.s3().prefix()).isEqualTo("kb/uploads");
        assertThat(properties.s3().connectTimeoutSeconds()).isEqualTo(7);
        assertThat(properties.s3().requestTimeoutSeconds()).isEqualTo(40);
        assertThat(properties.s3().maxRetries()).isEqualTo(4);
        assertThat(properties.s3().verifyOnStartup()).isTrue();
    }

    private static StorageProperties.S3 s3(String endpoint, String bucket, String prefix) {
        return new StorageProperties.S3(endpoint, "auto", bucket, prefix, true, "a", "s", "",
                5, 30, 3, false, true);
    }
}
