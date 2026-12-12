package com.zhaokx.personalkb.common.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * 10.4 启动校验。任何一项不通过都拒绝启动；错误信息只列环境变量名，不出现任何值：
 * 1) 必填密钥（mock profile 跳过）；2) 向量维度必须 1024；3) 存储目录可创建可写；
 * 4) 数据库必填变量存在。数值型配置的取值范围在各自 properties 的紧凑构造器里校验，
 * 绑定失败同样会阻止启动并在消息里给出变量名。
 */
@Component
public class StartupConfigValidator implements InitializingBean {

    private static final int REQUIRED_EMBEDDING_DIMENSIONS = 1024;

    private final DeepSeekProperties deepseek;
    private final ZhipuProperties zhipu;
    private final StorageProperties storage;
    private final Environment environment;
    private final ObjectProvider<JdbcConnectionDetails> jdbcConnectionDetails;

    public StartupConfigValidator(DeepSeekProperties deepseek, ZhipuProperties zhipu,
                                  StorageProperties storage, Environment environment,
                                  ObjectProvider<JdbcConnectionDetails> jdbcConnectionDetails) {
        this.deepseek = deepseek;
        this.zhipu = zhipu;
        this.storage = storage;
        this.environment = environment;
        this.jdbcConnectionDetails = jdbcConnectionDetails;
    }

    @Override
    public void afterPropertiesSet() {
        List<String> problems = new ArrayList<>();
        collectKeyProblems(problems);

        collectDimensionProblem(problems);
        collectStorageProblem(problems);
        collectDatabaseProblems(problems);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("启动校验失败，请检查以下环境变量：" + String.join("; ", problems));
        }
    }

    private void collectKeyProblems(List<String> problems) {
        if (isMockProfile()) {
            return;
        }
        if (isBlank(deepseek.apiKey())) {
            problems.add("DEEPSEEK_API_KEY 未配置");
        }
        if (isBlank(zhipu.apiKey())) {
            problems.add("ZAI_API_KEY（回退 ZHIPU_API_KEY）未配置");
        }
    }

    private void collectDimensionProblem(List<String> problems) {
        if (zhipu.embeddingDimensions() != REQUIRED_EMBEDDING_DIMENSIONS) {
            problems.add("ZHIPU_EMBEDDING_DIMENSIONS 必须等于 1024（表结构 vector(1024) 写死维度）");
        }
    }

    private void collectStorageProblem(List<String> problems) {
        if (storage.isS3()) {
            collectS3StorageProblem(problems);
            return;
        }
        Path dir = Path.of(storage.localDir());
        try {
            Files.createDirectories(dir);
        } catch (IOException ex) {
            problems.add("STORAGE_LOCAL_DIR 无法创建目录");
            return;
        }
        if (!StorageDirectories.isWritable(dir)) {
            problems.add("STORAGE_LOCAL_DIR 不可写");
        }
    }

    /** S3 只校验配置完整性（连通性与私有性由迁移脚本 verify 模式或 verify-on-startup 负责）。 */
    private void collectS3StorageProblem(List<String> problems) {
        StorageProperties.S3 s3 = storage.s3();
        if (s3.endpoint().isBlank()) {
            problems.add("STORAGE_S3_ENDPOINT 未配置");
        }
        if (s3.bucket().isBlank()) {
            problems.add("STORAGE_S3_BUCKET 未配置");
        }
        if (s3.region().isBlank()) {
            problems.add("STORAGE_S3_REGION 未配置");
        }
        boolean hasAccessKey = !s3.accessKey().isBlank();
        boolean hasSecretKey = !s3.secretKey().isBlank();
        if (hasAccessKey != hasSecretKey) {
            problems.add("STORAGE_S3_ACCESS_KEY 与 STORAGE_S3_SECRET_KEY 必须同时配置");
        } else if (!hasAccessKey) {
            problems.add("STORAGE_S3_ACCESS_KEY / STORAGE_S3_SECRET_KEY 未配置");
        }
    }

    private void collectDatabaseProblems(List<String> problems) {
        if (jdbcConnectionDetails.getIfAvailable() != null) {
            // @ServiceConnection 提供了连接信息，跳过对原始变量的检查
            return;
        }
        for (String name : List.of("DB_NAME", "DB_USER", "DB_PASSWORD")) {
            if (System.getenv(name) == null && environment.getProperty(name) == null) {
                problems.add(name + " 未配置");
            }
        }
    }

    private boolean isMockProfile() {
        for (String active : environment.getActiveProfiles()) {
            if ("mock".equals(active)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
