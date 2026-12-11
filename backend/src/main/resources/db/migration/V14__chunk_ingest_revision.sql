-- 已发布版本的切片代号（docs/05 §2.3 评审批次）：
-- 编辑/重新向量化期间旧切片继续服务，新切片按认领时的入库代号写入，
-- 只有 markReady 把 published_ingest_revision 切到同一代号后才对外可见。
-- 老数据回填：现有切片属于迁移时的已发布版本，不会因为迁移突然“消失”。
ALTER TABLE kb_chunk ADD COLUMN ingest_revision integer NOT NULL DEFAULT 0;

UPDATE kb_chunk k
SET ingest_revision = d.published_ingest_revision
FROM kb_document d
WHERE d.id = k.document_id;

CREATE INDEX idx_chunk_document_ingest_revision ON kb_chunk (document_id, ingest_revision);
