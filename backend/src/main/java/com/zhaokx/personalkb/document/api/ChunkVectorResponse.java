package com.zhaokx.personalkb.document.api;

import java.util.Arrays;
import java.util.UUID;

/**
 * 7.5 向量详情：切片 ID、模型、维度、范数与全量数值。
 */
public record ChunkVectorResponse(UUID chunkId, String model, int dimensions, double norm, double[] values) {

    public static ChunkVectorResponse of(UUID chunkId, String model, double[] values) {
        double sumSquares = 0.0;
        for (double value : values) {
            sumSquares += value * value;
        }
        return new ChunkVectorResponse(chunkId, model, values.length, Math.sqrt(sumSquares), values);
    }

    public ChunkVectorResponse {
        values = values == null ? new double[0] : Arrays.copyOf(values, values.length);
    }
}
