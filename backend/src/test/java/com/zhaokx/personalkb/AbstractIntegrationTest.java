package com.zhaokx.personalkb;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 集成测试基类：Testcontainers pgvector/pgvector:pg17（13.2 硬性要求），mock profile；
 * 巡检间隔调大到 1 小时（避免 60s 巡检干扰状态断言），需要巡检的用例直接调 worker.inspect()；
 * 存储目录固定到 target/test-uploads（gitignored）。
 */
@SpringBootTest(properties = {
        "app.ingest.inspection-interval-ms=3600000",
        "app.category.embedding-backfill-initial-delay-ms=3600000",
        "app.memo.preset-category-initial-delay-ms=3600000",
        "app.storage.local-dir=target/test-uploads"
})
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@Import(TestcontainersConfiguration.class)
public abstract class AbstractIntegrationTest {

    @Autowired
    protected MockMvc mockMvc;

    protected String impactToken(String path) throws Exception {
        var response = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get(path + "/delete-impact"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse();
        return tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsByteArray())
                .path("data").path("confirmation").asString();
    }
}
