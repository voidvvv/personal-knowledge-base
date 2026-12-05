package com.zhaokx.personalkb.llm;

import java.util.List;

/**
 * 向量化结果批次：向量、模型名与维度。向量顺序与输入一一对应。
 */
public record EmbeddingBatch(List<double[]> vectors, String model, int dimensions) {
    public EmbeddingBatch {
        vectors = List.copyOf(vectors);
    }
}
