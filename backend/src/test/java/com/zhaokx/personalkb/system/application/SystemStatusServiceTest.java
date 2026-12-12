package com.zhaokx.personalkb.system.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.common.config.DeepSeekProperties;
import com.zhaokx.personalkb.common.config.StorageProperties;
import com.zhaokx.personalkb.common.config.ZhipuProperties;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.info.BuildProperties;

/**
 * 状态数据只报是否配置，不返回任何密钥值。
 */
class SystemStatusServiceTest {

    private SystemStatusService service(StorageProperties storage) {
        Properties props = new Properties();
        props.setProperty("version", "0.0.1-TEST");
        return new SystemStatusService(
                new DeepSeekProperties("u", "sk-secret-value", "deepseek-flash", 120, 2048, 0.3),
                new ZhipuProperties("u", "zp-secret-value", "embedding-3", 1024, 30, 4),
                storage, new BuildProperties(props));
    }

    @Test
    void status_reportsFlagsWithoutValues(@TempDir Path tempDir) {
        SystemStatusResponse status = service(new StorageProperties("local",
                tempDir.toString(), null)).getStatus();
        assertThat(status.version()).isEqualTo("0.0.1-TEST");
        assertThat(status.chatModel()).isEqualTo("deepseek-flash");
        assertThat(status.embeddingModel()).isEqualTo("embedding-3");
        assertThat(status.embeddingDimensions()).isEqualTo(1024);
        assertThat(status.deepseekApiKeyConfigured()).isTrue();
        assertThat(status.zhipuApiKeyConfigured()).isTrue();
        assertThat(status.storageDirConfigured()).isTrue();
        assertThat(status.toString()).doesNotContain("sk-secret-value", "zp-secret-value");
    }
}
