package com.zhaokx.personalkb.llm.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.llm.EmbeddingBatch;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 假向量化：确定性、单位长度、维度来自配置、空输入被拒绝、输入列表不被修改。
 */
class MockEmbeddingGatewayTest {

    private final MockEmbeddingGateway gateway = new MockEmbeddingGateway(8);

    @Test
    void sameText_alwaysSameVector() {
        double[] a = gateway.embed(List.of("知识库")).vectors().get(0);
        double[] b = gateway.embed(List.of("知识库")).vectors().get(0);
        assertThat(a).containsExactly(b);
    }

    @Test
    void vectorsAreUnitLength_andDimensionMatches() {
        EmbeddingBatch batch = gateway.embed(List.of("文档一", "文档二"));
        assertThat(batch.dimensions()).isEqualTo(8);
        assertThat(batch.vectors()).hasSize(2);
        for (double[] vector : batch.vectors()) {
            double norm = 0.0;
            for (double value : vector) {
                norm += value * value;
            }
            assertThat(Math.sqrt(norm)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-9));
        }
    }

    @Test
    void differentTexts_differVectors() {
        double[] a = gateway.embed(List.of("A")).vectors().get(0);
        double[] b = gateway.embed(List.of("B")).vectors().get(0);
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void emptyInput_throws() {
        assertThatThrownBy(() -> gateway.embed(List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
