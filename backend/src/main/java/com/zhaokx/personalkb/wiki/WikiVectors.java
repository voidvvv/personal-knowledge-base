package com.zhaokx.personalkb.wiki;

import com.pgvector.PGvector;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.LlmException;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class WikiVectors {

    private static final int DIMENSIONS = 1024;

    record Vector(PGvector value, String model) {
        static final Vector MISSING = new Vector(null, null);
    }

    private final EmbeddingGateway embeddings;

    WikiVectors(EmbeddingGateway embeddings) {
        this.embeddings = embeddings;
    }

    Vector embed(String text) {
        if (text.isBlank()) {
            return Vector.MISSING;
        }
        try {
            EmbeddingBatch batch = embeddings.embed(List.of(WikiValidation.truncate(text, 1800)));
            return batch.vectors().isEmpty() ? Vector.MISSING : vector(batch.vectors().getFirst(), batch.model());
        } catch (LlmException ex) {
            return Vector.MISSING;
        }
    }

    static Vector vector(double[] values, String model) {
        if (values.length != DIMENSIONS) {
            return Vector.MISSING;
        }
        float[] floats = new float[DIMENSIONS];
        double norm = 0.0;
        for (int index = 0; index < floats.length; index++) {
            floats[index] = (float) values[index];
            if (!Float.isFinite(floats[index])) {
                return Vector.MISSING;
            }
            norm += (double) floats[index] * floats[index];
        }
        return norm == 0 ? Vector.MISSING : new Vector(new PGvector(floats), model);
    }
}
