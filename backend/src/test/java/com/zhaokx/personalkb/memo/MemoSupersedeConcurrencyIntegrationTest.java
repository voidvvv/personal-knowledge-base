package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.json.JsonMapper;

/**
 * docs/05 §8：真正两个事务并发地互相取代，必须由同一更替范围的事务级锁串行化：
 * 恰好一个成功、一个 409，库里不会形成 A→B→A 的环。
 */
class MemoSupersedeConcurrencyIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(7000);

    @Autowired
    private JdbcClient jdbcClient;

    private RequestPostProcessor nextIp() {
        return request -> {
            request.setRemoteAddr("10.31." + IP_COUNTER.getAndIncrement() + ".5");
            return request;
        };
    }

    private String createMemo(String content) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/memos").with(nextIp())
                        .contentType("application/json").content("{\"content\":\"" + content + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("id").asString();
    }

    private void markRetrievable(String memoId) {
        jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'READY', published_ingest_revision = ingest_revision
                WHERE id = :id
                """)
                .param("id", UUID.fromString(memoId)).update();
    }

    private int supersede(String oldId, String newId) throws Exception {
        return mockMvc.perform(put("/api/v1/memos/" + oldId + "/supersede").with(nextIp())
                        .contentType("application/json")
                        .content("{\"byMemoId\":\"" + newId + "\"}"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void twoTransactionsMutuallySuperseding_oneWinsOneConflicts_noCycle() throws Exception {
        String aId = createMemo("并发成环-A");
        String bId = createMemo("并发成环-B");
        markRetrievable(aId);
        markRetrievable(bId);

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            futures.add(pool.submit(() -> {
                barrier.await();
                return supersede(aId, bId);
            }));
            futures.add(pool.submit(() -> {
                barrier.await();
                return supersede(bId, aId);
            }));
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }

        // 两条备忘里恰好一条被取代，不会两边都写上
        Long superseded = jdbcClient.sql("""
                SELECT count(*) FROM kb_memo
                WHERE document_id IN (:a, :b) AND superseded_by IS NOT NULL
                """).param("a", UUID.fromString(aId)).param("b", UUID.fromString(bId))
                .query(Long.class).single();
        assertThat(superseded).isEqualTo(1);
        // 从任一条出发沿 superseded_by 最多走两步，不能回到起点（无环）
        for (String start : List.of(aId, bId)) {
            Integer cycle = jdbcClient.sql("""
                    WITH RECURSIVE chain(id, next_id, depth) AS (
                        SELECT document_id, superseded_by, 0 FROM kb_memo WHERE document_id = :start
                        UNION ALL
                        SELECT m.document_id, m.superseded_by, c.depth + 1
                        FROM kb_memo m JOIN chain c ON m.document_id = c.next_id
                        WHERE c.depth < 5
                    )
                    SELECT count(*) FROM chain WHERE id = :start AND depth > 0
                    """).param("start", UUID.fromString(start)).query(Integer.class).single();
            assertThat(cycle).as("chain from " + start).isZero();
        }
    }
}
