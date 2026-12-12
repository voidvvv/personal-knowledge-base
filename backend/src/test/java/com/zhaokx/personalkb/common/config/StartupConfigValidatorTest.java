package com.zhaokx.personalkb.common.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.mock.env.MockEnvironment;

/**
 * 评审 M0-4：10.4 启动校验器单元测试（不启动 Spring，直接构造）。
 * 非 mock 缺密钥抛 IllegalStateException 且只列变量名不含值；mock profile 跳过密钥校验；
 * DB 三变量缺失或部分缺失列出缺失变量名；维度不为 1024、存储目录建不出来也列出。
 */
class StartupConfigValidatorTest {

    private static final String EXPECTED_PREFIX = "启动校验失败，请检查以下环境变量：";

    @TempDir
    Path tempDir;

    @Test
    void nonMock_missingKeys_throwsListingNamesWithoutValues() {
        var validator = new StartupConfigValidator(
                deepseekWithKey(""),
                zhipuWith("", 1024),
                storageAt(tempDir),
                prodEnvironment(),
                jdbcProviderPresent());
        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(EXPECTED_PREFIX
                        + "DEEPSEEK_API_KEY 未配置; ZAI_API_KEY（回退 ZHIPU_API_KEY）未配置");
    }

    @Test
    void mockProfile_missingKeys_doesNotThrow() {
        var environment = prodEnvironment();
        environment.setActiveProfiles("mock");
        environment.setProperty("DB_NAME", "knowledge_base");
        environment.setProperty("DB_USER", "kb");
        environment.setProperty("DB_PASSWORD", "dummy");
        var validator = new StartupConfigValidator(
                deepseekWithKey(""),
                zhipuWith("", 1024),
                storageAt(tempDir),
                environment,
                jdbcProviderPresent());
        assertThatCode(validator::afterPropertiesSet).doesNotThrowAnyException();
    }

    @Test
    void dbVarsMissing_allThree_listed() {
        assumeTrue(noDbEnvVars(), "进程环境里已有 DB_* 变量，跳过");
        var validator = new StartupConfigValidator(
                deepseekWithKey(""),
                zhipuWith("", 1024),
                storageAt(tempDir),
                mockProfileEnvironment(),
                jdbcProviderAbsent());
        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(EXPECTED_PREFIX + "DB_NAME 未配置; DB_USER 未配置; DB_PASSWORD 未配置");
    }

    @Test
    void dbVarsPartial_listedOnlyMissing() {
        assumeTrue(System.getenv("DB_PASSWORD") == null, "进程环境里已有 DB_PASSWORD，跳过");
        var environment = mockProfileEnvironment();
        environment.setProperty("DB_NAME", "knowledge_base");
        environment.setProperty("DB_USER", "kb");
        var validator = new StartupConfigValidator(
                deepseekWithKey(""),
                zhipuWith("", 1024),
                storageAt(tempDir),
                environment,
                jdbcProviderAbsent());
        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(EXPECTED_PREFIX + "DB_PASSWORD 未配置");
    }

    @Test
    void dimensionNot1024_listed() {
        var environment = prodEnvironmentWithDbVars();
        var validator = new StartupConfigValidator(
                deepseekWithKey("test-key"),
                zhipuWith("test-key", 512),
                storageAt(tempDir),
                environment,
                jdbcProviderAbsent());
        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(EXPECTED_PREFIX
                        + "ZHIPU_EMBEDDING_DIMENSIONS 必须等于 1024（表结构 vector(1024) 写死维度）");
    }

    @Test
    void s3StorageMissingConfiguration_listsVariableNamesWithoutValues() {
        var storage = new StorageProperties("s3", tempDir.toString(), new StorageProperties.S3(
                "", "auto", "", "", true, "", "", "", 5, 30, 3, false, true));
        var validator = new StartupConfigValidator(
                deepseekWithKey("test-key"),
                zhipuWith("test-key", 1024),
                storage,
                prodEnvironmentWithDbVars(),
                jdbcProviderAbsent());
        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STORAGE_S3_ENDPOINT 未配置")
                .hasMessageContaining("STORAGE_S3_BUCKET 未配置")
                .hasMessageContaining("STORAGE_S3_ACCESS_KEY / STORAGE_S3_SECRET_KEY 未配置");
    }

    @Test
    void s3StoragePartialCredentials_reportedTogether() {
        var storage = new StorageProperties("s3", tempDir.toString(), new StorageProperties.S3(
                "https://acct.r2.cloudflarestorage.com", "auto", "kb", "", true, "AK", "",
                "", 5, 30, 3, false, true));
        var validator = new StartupConfigValidator(
                deepseekWithKey("test-key"),
                zhipuWith("test-key", 1024),
                storage,
                prodEnvironmentWithDbVars(),
                jdbcProviderAbsent());
        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("必须同时配置");
    }

    @Test
    void storageDirUnderExistingFile_cannotBeCreated_listed() throws Exception {
        var environment = prodEnvironmentWithDbVars();
        var blockingFile = tempDir.resolve("blocking.txt");
        Files.writeString(blockingFile, "blocker");
        var validator = new StartupConfigValidator(
                deepseekWithKey("test-key"),
                zhipuWith("test-key", 1024),
                new StorageProperties("local", blockingFile.resolve("sub").toString(), null),
                environment,
                jdbcProviderAbsent());
        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(EXPECTED_PREFIX + "STORAGE_LOCAL_DIR 无法创建目录");
    }

    private DeepSeekProperties deepseekWithKey(String apiKey) {
        return new DeepSeekProperties("https://api.deepseek.com", apiKey, "deepseek-flash", 120, 2048, 0.3);
    }

    private ZhipuProperties zhipuWith(String apiKey, int dimensions) {
        return new ZhipuProperties("https://open.bigmodel.cn/api/paas/v4", apiKey, "embedding-3", dimensions, 30, 4);
    }

    private StorageProperties storageAt(Path dir) {
        return new StorageProperties("local", dir.toString(), null);
    }

    private MockEnvironment prodEnvironment() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        return environment;
    }

    /** prod profile 且 DB 三变量齐全（经 MockEnvironment 提供），隔离进程环境差异。 */
    private MockEnvironment prodEnvironmentWithDbVars() {
        var environment = prodEnvironment();
        environment.setProperty("DB_NAME", "knowledge_base");
        environment.setProperty("DB_USER", "kb");
        environment.setProperty("DB_PASSWORD", "dummy");
        return environment;
    }

    private MockEnvironment mockProfileEnvironment() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("mock");
        return environment;
    }

    private static boolean noDbEnvVars() {
        return System.getenv().keySet().stream().noneMatch(name -> name.startsWith("DB_"));
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<JdbcConnectionDetails> jdbcProviderPresent() {
        ObjectProvider<JdbcConnectionDetails> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mock(JdbcConnectionDetails.class));
        return provider;
    }

    private ObjectProvider<JdbcConnectionDetails> jdbcProviderAbsent() {
        ObjectProvider<JdbcConnectionDetails> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }
}
