-- 16.10 知识库描述向量化：描述向量表与 HNSW 索引（只建表与索引）。
-- description 列不改约束：保持可空。"无描述 → 无向量行 → 不参与自动匹配"
-- 是有意的语义，必填校验放在应用层，不改库约束。
CREATE TABLE kb_category_embedding (
    category_id     uuid         NOT NULL,
    embedding       vector(1024) NOT NULL,
    embedding_model varchar(64)  NOT NULL,
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_category_embedding PRIMARY KEY (category_id),
    CONSTRAINT fk_category_embedding_category FOREIGN KEY (category_id)
        REFERENCES kb_category (id) ON DELETE CASCADE
);

CREATE INDEX idx_category_embedding_hnsw
    ON kb_category_embedding USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64);
