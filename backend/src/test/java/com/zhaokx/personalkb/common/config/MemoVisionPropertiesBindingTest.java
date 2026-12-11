package com.zhaokx.personalkb.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * 10.4 绑定校验：`app.memo.vision` 与既有 `app.memo`（record）在同一前缀下并存，
 * 既有备忘配置不被新子树的未知属性影响；新配置项按 MEMO_* 环境变量名的映射绑定。
 */
class MemoVisionPropertiesBindingTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues(
                    "app.memo.max-content-chars=4000",
                    "app.memo.image-max-bytes=10485760",
                    "app.memo.max-images-per-memo=9",
                    "app.memo.image-min-free-bytes=1073741824",
                    "app.memo.organize-enabled=true",
                    "app.memo.organize-similar-count=3",
                    "app.memo.organize-timeout-seconds=30",
                    "app.memo.vision.enabled=false",
                    "app.memo.vision.model=glm-4.1v-thinking-flash",
                    "app.memo.vision.timeout-seconds=42",
                    "app.memo.vision.claim-timeout-seconds=120",
                    "app.memo.vision.inspection-interval-ms=60000",
                    "app.memo.vision.orphan-cleanup-enabled=false",
                    "app.memo.vision.orphan-grace-hours=48",
                    "app.memo.vision.orphan-cleanup-interval-ms=3600000",
                    "app.memo.vision.orphan-cleanup-initial-delay-ms=0");

    @Test
    void visionSubtreeBindsWithoutBreakingExistingMemoProperties() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            MemoProperties memo = context.getBean(MemoProperties.class);
            assertThat(memo.maxContentChars()).isEqualTo(4000);
            assertThat(memo.organizeEnabled()).isTrue();
            MemoVisionProperties vision = context.getBean(MemoVisionProperties.class);
            assertThat(vision.enabled()).isFalse();
            assertThat(vision.model()).isEqualTo("glm-4.1v-thinking-flash");
            assertThat(vision.timeoutSeconds()).isEqualTo(42);
            assertThat(vision.claimTimeoutSeconds()).isEqualTo(120);
            assertThat(vision.inspectionIntervalMs()).isEqualTo(60_000L);
            assertThat(vision.orphanCleanupEnabled()).isFalse();
            assertThat(vision.orphanGraceHours()).isEqualTo(48);
            assertThat(vision.orphanCleanupInitialDelayMs()).isZero();
        });
    }

    @Test
    void invalidVisionValueFailsStartup() {
        runner.withPropertyValues("app.memo.vision.timeout-seconds=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({MemoProperties.class, MemoVisionProperties.class})
    static class Config {
    }
}
