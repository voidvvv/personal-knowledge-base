package com.zhaokx.personalkb.llm.mock;

import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;

/**
 * 假向量化：按输入文本哈希做种子生成确定性单位向量。
 * 相同文本向量相同、不同文本向量不同，供联调与检索测试使用。
 */
public final class MockEmbeddingGateway implements EmbeddingGateway {

    private final int dimensions;

    public MockEmbeddingGateway(int dimensions) {
        this.dimensions = dimensions;
    }

    @Override
    public EmbeddingBatch embed(List<String> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("inputs 不能为空");
        }
        var vectors = inputs.stream().map(this::embedOne).toList();
        return new EmbeddingBatch(vectors, "mock-embedding", dimensions);
    }

    private double[] embedOne(String text) {
        CRC32 crc = new CRC32();
        crc.update(text.getBytes(StandardCharsets.UTF_8));
        Random random = new Random(crc.getValue());
        double[] vector = new double[dimensions];
        double sumSquares = 0.0;
        for (int i = 0; i < dimensions; i++) {
            vector[i] = random.nextGaussian();
            sumSquares += vector[i] * vector[i];
        }
        double norm = Math.sqrt(sumSquares);
        for (int i = 0; i < dimensions; i++) {
            vector[i] = vector[i] / norm;
        }
        return vector;
    }
}
