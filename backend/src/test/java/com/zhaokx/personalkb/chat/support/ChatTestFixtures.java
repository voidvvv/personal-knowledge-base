package com.zhaokx.personalkb.chat.support;

import com.pgvector.PGvector;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * M4 集成测试夹具：受控向量网关（关键词→单位轴向量，检索结果确定）与
 * 可编排的对话网关（记录每次调用、可注入行为），以及测试数据播种工具。
 */
public final class ChatTestFixtures {

    public static final String KEYWORD_ONBOARDING = "入职";
    public static final String KEYWORD_MEDICAL = "体检";
    public static final String KEYWORD_REIMBURSE = "报销";
    public static final String KEYWORD_COIN = "繁星斗数";
    /** 轴序（向量轴 0..n）与关键词绑定：与夹具关键词一一对应。 */
    private static final List<String> AXES = List.of(KEYWORD_ONBOARDING, KEYWORD_MEDICAL, KEYWORD_REIMBURSE, KEYWORD_COIN);
    public static final int DIMENSIONS = 1024;

    private ChatTestFixtures() {
    }

    /** 受控向量网关：文本包含某个关键词时返回该关键词的单位轴向量，否则返回与全轴正交的向量。 */
    public static com.zhaokx.personalkb.llm.EmbeddingGateway keywordEmbeddingGateway() {
        return inputs -> {
            List<double[]> vectors = new ArrayList<>();
            for (String input : inputs) {
                vectors.add(vectorFor(input));
            }
            return new com.zhaokx.personalkb.llm.EmbeddingBatch(vectors, "stub-embedding", DIMENSIONS);
        };
    }

    /** 关键词 → 单位轴向量；多个关键词命中时取第一个；都不命中返回零向量。 */
    static double[] vectorFor(String text) {
        double[] vector = new double[DIMENSIONS];
        for (int axis = 0; axis < AXES.size(); axis++) {
            if (text.contains(AXES.get(axis))) {
                vector[axis] = 1.0;
                return vector;
            }
        }
        return vector;
    }

    /** double[] 转 float[]（pgvector 存储为 float4）。 */
    private static PGvector toFloatVector(double[] values) {
        float[] floats = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            floats[i] = (float) values[i];
        }
        return new PGvector(floats);
    }

    /** 播种文档与切片：文档标题、若干 (关键词, 内容) 切片。 */
    public static UUID seedDocument(JdbcClient jdbc, UUID categoryId, String title, String[][] chunks) {
        return seedDocument(jdbc, categoryId, title, chunks, false);
    }

    public static UUID seedDocument(JdbcClient jdbc, UUID categoryId, String title, String[][] chunks, boolean upload) {
        UUID documentId = UUID.randomUUID();
        if (upload) {
            jdbc.sql("""
                    INSERT INTO kb_document (id, category_id, source_type, title, status, char_count, chunk_count,
                        file_name, storage_key, content_sha256)
                    VALUES (?, ?, 'UPLOAD', ?, 'READY', 100, ?, 'test.txt', ?, repeat('a',64))
                    """).params(documentId, categoryId, title, chunks.length, documentId + ".txt").update();
        } else {
            jdbc.sql("""
                    INSERT INTO kb_document (id, category_id, source_type, title, status, char_count, chunk_count, source_url)
                    VALUES (:id, :categoryId, 'WEB', :title, 'READY', 100, :chunkCount, :sourceUrl)
                    """)
                    .param("id", documentId)
                    .param("categoryId", categoryId)
                    .param("title", title)
                    .param("chunkCount", chunks.length)
                    .param("sourceUrl", "https://example.com/" + title)
                    .update();
        }
        for (int i = 0; i < chunks.length; i++) {
            String keyword = chunks[i][0];
            String content = chunks[i][1];
            UUID chunkId = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path, content,
                        char_count, embedding, embedding_model)
                    VALUES (:id, :documentId, :categoryId, :chunkIndex, :headingPath, :content,
                        :charCount, CAST(:embedding AS vector), 'stub-embedding')
                    """)
                    .param("id", chunkId)
                    .param("documentId", documentId)
                    .param("categoryId", categoryId)
                    .param("chunkIndex", i)
                    .param("headingPath", "第一章")
                    .param("content", content)
                    .param("charCount", content.length())
                    .param("embedding", toFloatVector(vectorFor(keyword)))
                    .update();
        }
        return documentId;
    }
}

