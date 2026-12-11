-- 记忆时效与版本修复（docs/05 §3）：备忘归档/清除正文、编辑修订历史、已发布索引代号。
-- 说明：图片/OCR 是独立里程碑，本批不建 kb_memo_image；原计划给图片的 V9 编号顺延。
ALTER TABLE kb_memo ADD COLUMN archived_at timestamptz;
ALTER TABLE kb_memo ADD COLUMN purged_at timestamptz;

ALTER TABLE kb_document ADD COLUMN published_ingest_revision integer NOT NULL DEFAULT 0;

-- 已有 READY 行的已发布代号回填为当前入库代号，避免迁移后把旧备忘藏起来。
UPDATE kb_document SET published_ingest_revision = ingest_revision WHERE status = 'READY';

CREATE TABLE kb_memo_revision (
    id           uuid         NOT NULL,
    document_id  uuid         NOT NULL,
    version      integer      NOT NULL,
    content      text         NOT NULL,
    kind         varchar(16),
    valid_from   timestamptz,
    valid_until  timestamptz,
    change_type  varchar(16)  NOT NULL,
    change_note  varchar(500),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_memo_revision PRIMARY KEY (id),
    CONSTRAINT fk_memo_revision_document FOREIGN KEY (document_id)
        REFERENCES kb_document (id) ON DELETE CASCADE,
    CONSTRAINT uk_memo_revision_document_version UNIQUE (document_id, version),
    CONSTRAINT ck_memo_revision_kind CHECK (
        kind IS NULL OR kind IN ('FACT', 'EVENT', 'TEMPORARY')),
    CONSTRAINT ck_memo_revision_change_type CHECK (
        change_type IN ('CORRECTION', 'VERSION')),
    CONSTRAINT ck_memo_revision_valid_until CHECK (
        valid_until IS NULL OR valid_from IS NULL OR valid_from < valid_until)
);

CREATE INDEX idx_memo_revision_document ON kb_memo_revision (document_id, version DESC);
CREATE INDEX idx_memo_archived_at ON kb_memo (archived_at);
