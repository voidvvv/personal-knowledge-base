package com.zhaokx.personalkb.category.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.category.domain.CategoryEmbeddingBackfillTarget;
import com.zhaokx.personalkb.category.domain.CategoryEmbeddingRepository;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.LlmException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 16.10 回填任务单元测试：缺行/过期目标逐库 embed + upsert；
 * 单库失败不中断整体（后续目标继续回填）。
 */
class CategoryDescriptionEmbeddingTaskTest {

    private final CategoryEmbeddingRepository repository = mock(CategoryEmbeddingRepository.class);
    private final EmbeddingGateway gateway = mock(EmbeddingGateway.class);
    private final CategoryDescriptionEmbeddingTask task =
            new CategoryDescriptionEmbeddingTask(repository, gateway, 60000);

    @Test
    void runOnce_embedsAndUpsertsEachTarget() {
        var first = new CategoryEmbeddingBackfillTarget(UUID.randomUUID(), "描述一");
        var second = new CategoryEmbeddingBackfillTarget(UUID.randomUUID(), "描述二");
        when(repository.findBackfillTargets()).thenReturn(List.of(first, second));
        when(gateway.embed(List.of("描述一"))).thenReturn(new EmbeddingBatch(List.of(new double[] {1.0}), "m", 1));
        when(gateway.embed(List.of("描述二"))).thenReturn(new EmbeddingBatch(List.of(new double[] {2.0}), "m", 1));
        int done = task.runOnce();
        org.assertj.core.api.Assertions.assertThat(done).isEqualTo(2);
        verify(repository).upsert(first.categoryId(), new double[] {1.0}, "m");
        verify(repository).upsert(second.categoryId(), new double[] {2.0}, "m");
    }

    /** 16.10：单库失败不中断整体——失败目标跳过，后续目标照常回填。 */
    @Test
    void runOnce_singleFailureDoesNotStopOthers() {
        var failing = new CategoryEmbeddingBackfillTarget(UUID.randomUUID(), "失败描述");
        var healthy = new CategoryEmbeddingBackfillTarget(UUID.randomUUID(), "正常描述");
        when(repository.findBackfillTargets()).thenReturn(List.of(failing, healthy));
        when(gateway.embed(List.of("失败描述"))).thenThrow(new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, "模拟失败"));
        when(gateway.embed(List.of("正常描述"))).thenReturn(new EmbeddingBatch(List.of(new double[] {3.0}), "m", 1));
        int done = task.runOnce();
        org.assertj.core.api.Assertions.assertThat(done).isEqualTo(1);
        verify(repository, org.mockito.Mockito.never()).upsert(org.mockito.ArgumentMatchers.eq(failing.categoryId()), any(), any());
        verify(repository).upsert(healthy.categoryId(), new double[] {3.0}, "m");
    }
}
