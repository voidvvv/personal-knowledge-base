package com.zhaokx.personalkb.category;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.category.application.CategoryService;
import com.zhaokx.personalkb.category.domain.Category;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A2（M2 评审）：知识库乐观锁并发场景。两个请求基于同一 version 并发更新，
 * 数据库端 WHERE version 条件让后提交者拿 409 CATEGORY_VERSION_CONFLICT，
 * version 只前进一次，先提交者的修改不被静默覆盖。
 */
class CategoryVersionConflictIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private CategoryService categoryService;

    /** 后台线程里执行一次 update：成功返回 1，409 返回 0，其他异常向上抛。 */
    private int updateInThread(CountDownLatch start, UUID id, String name, int baseVersion) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        try {
            categoryService.update(id, name, "并发更新描述", baseVersion);
            return 1;
        } catch (ApiException ex) {
            if (ex.getErrorCode() == ErrorCode.CATEGORY_VERSION_CONFLICT) {
                return 0;
            }
            throw ex;
        }
    }

    @Test
    void concurrentUpdates_sameBaseVersion_oneWinsOtherConflicts() throws Exception {
        Category created = categoryService.create("并发更新-" + UUID.randomUUID().toString().substring(0, 8), "并发测试描述");
        UUID id = created.id();
        int baseVersion = created.version();

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var futureA = pool.submit(() -> updateInThread(start, id, "并发更新-A-" + baseVersion, baseVersion));
            var futureB = pool.submit(() -> updateInThread(start, id, "并发更新-B-" + baseVersion, baseVersion));
            start.countDown();
            int wins = futureA.get(30, TimeUnit.SECONDS) + futureB.get(30, TimeUnit.SECONDS);

            assertThat(wins).as("恰好一个请求成功").isEqualTo(1);
            Category after = categoryService.get(id);
            assertThat(after.version()).as("version 只前进一次").isEqualTo(baseVersion + 1);
            assertThat(after.name()).startsWith("并发更新-");
        } finally {
            pool.shutdownNow();
        }
    }
}
