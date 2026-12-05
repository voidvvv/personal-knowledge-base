package com.zhaokx.personalkb.document.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 3.5 批次规划：每批最多 16 条、总字符不超过 2000、保持顺序、单条超限独占一批。
 */
class VectorBatchPlannerTest {

    private final VectorBatchPlanner planner = new VectorBatchPlanner();

    @Test
    void plan_emptyInput_returnsNoBatches() {
        assertThat(planner.plan(List.of())).isEmpty();
    }

    @Test
    void plan_respectsItemLimit() {
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < 35; i++) {
            texts.add("ab"); // 每条 2 字符
        }
        var batches = planner.plan(texts);
        assertThat(batches).hasSize(3); // 16 + 16 + 3
        batches.forEach(batch -> assertThat(batch.size()).isLessThanOrEqualTo(16));
    }

    @Test
    void plan_respectsCharLimit() {
        List<String> texts = List.of("x".repeat(900), "x".repeat(900), "x".repeat(900));
        var batches = planner.plan(texts);
        // 900+900 超过 2000 → 第二条进新批次
        assertThat(batches).hasSize(2);
        batches.forEach(batch -> assertThat(batch.stream().mapToInt(String::length).sum())
                .isLessThanOrEqualTo(2000));
    }

    @Test
    void plan_oversizedSingleTextGetsOwnBatch() {
        List<String> texts = List.of("y".repeat(2500), "短", "短");
        var batches = planner.plan(texts);
        assertThat(batches).hasSize(2);
        assertThat(batches.get(0)).hasSize(1);
        assertThat(batches.get(1)).hasSize(2);
    }

    @Test
    void plan_preservesOrder() {
        List<String> texts = List.of("一", "二", "三", "四", "五");
        var batches = planner.plan(texts);
        var flattened = batches.stream().flatMap(List::stream).toList();
        assertThat(flattened).containsExactlyElementsOf(texts);
    }
}
