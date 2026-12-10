package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * updatedAt guard: kb_memo.updated_at must advance after every memo-editing operation.
 * PM rule (2026-12-10): after content edit, validity set/invalidate/clear, supersede,
 * unsupersede — the returned updatedAt must be strictly later than before the op.
 */
class MemoUpdatedAtIntegrationTest extends AbstractIntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.simple.JdbcClient jdbcClient;

    private org.springframework.jdbc.core.simple.JdbcClient jdbcClient() {
        return jdbcClient;
    }

    @Test
    void updatedAt_advancesAfterEveryEditOperation() throws Exception {
        String id = createMemo("原始正文");
        Instant t0 = updatedAtOf(id);

        // 修改正文（带版本号）
        put(id, "{\"content\":\"新正文\",\"version\":0}");
        Instant t1 = updatedAtOf(id);
        assertThat(t1).isAfter(t0);

        // 设有效期
        put(id + "/validity", "{\"validUntil\":\"2030-01-01T00:00:00+08:00\"}");
        Instant t2 = updatedAtOf(id);
        assertThat(t2).isAfter(t1);

        // 标失效
        post(id + "/invalidate", "{}");
        Instant t3 = updatedAtOf(id);
        assertThat(t3).isAfter(t2);

        // 清除有效期（恢复）
        put(id + "/validity", "{}");
        Instant t4 = updatedAtOf(id);
        assertThat(t4).isAfter(t3);

        // 取代（另建一条；目标必须已就绪，docs/05 §2.2）
        String byId = createMemo("取代用的那条");
        jdbcClient().sql("""
                UPDATE kb_document SET status = 'READY', published_ingest_revision = ingest_revision
                WHERE id = :id
                """).param("id", java.util.UUID.fromString(byId)).update();
        put(id + "/supersede", "{\"byMemoId\":\"" + byId + "\"}");
        Instant t5 = updatedAtOf(id);
        assertThat(t5).isAfter(t4);

        // 撤销取代
        delete(id + "/supersede");
        Instant t6 = updatedAtOf(id);
        assertThat(t6).isAfter(t5);
    }

    // ---------- helpers ----------

    private String createMemo(String content) throws Exception {
        var post = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/memos")
                .contentType("application/json")
                .content("{\"content\":\"" + content + "\"}");
        org.springframework.test.web.servlet.MvcResult result =
                mockMvc.perform(post).andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isCreated()).andReturn();
        return com.jayway.jsonpath.JsonPath.read(body(result), "$.data.id").toString();
    }

    private Instant updatedAtOf(String id) throws Exception {
        var get = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/memos/" + id);
        org.springframework.test.web.servlet.MvcResult result = mockMvc.perform(get).andReturn();
        String value = com.jayway.jsonpath.JsonPath.read(body(result), "$.data.updatedAt").toString();
        return Instant.parse(value);
    }

    private String body(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private void put(String path, String json) throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/memos/" + path)
                        .contentType("application/json").content(json))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isOk());
        Thread.sleep(2);
    }

    private void post(String path, String json) throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/memos/" + path)
                        .contentType("application/json").content(json))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isOk());
        Thread.sleep(2);
    }

    private void delete(String path) throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/v1/memos/" + path))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isOk());
        Thread.sleep(2);
    }
}
