-- v3 备忘（17.2.5）：一建 kb_memo（17.2.1 三条约束、两个二级索引），二文档表加入库代号，
-- 三来源类型约束加 MEMO，四预置"备忘"知识库（17.2.3，固定编号，做法同 V2 的"默认知识库"）。
CREATE TABLE kb_memo (
    document_id               uuid         NOT NULL,
    content                   text         NOT NULL,
    valid_from                timestamptz,
    valid_until               timestamptz,
    superseded_by             uuid,
    superseded_at             timestamptz,
    kind                      varchar(16),
    organize_status           varchar(16)  NOT NULL DEFAULT 'NONE',
    organize_suggestions      jsonb        NOT NULL DEFAULT '[]',
    organize_updated_at       timestamptz,
    image_recognition_enabled boolean      NOT NULL DEFAULT true,
    created_at                timestamptz  NOT NULL DEFAULT now(),
    updated_at                timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_memo PRIMARY KEY (document_id),
    CONSTRAINT fk_memo_document FOREIGN KEY (document_id)
        REFERENCES kb_document (id) ON DELETE CASCADE,
    CONSTRAINT fk_memo_superseded_by FOREIGN KEY (superseded_by)
        REFERENCES kb_memo (document_id) ON DELETE SET NULL,
    CONSTRAINT ck_memo_valid_until CHECK (
        valid_until IS NULL OR valid_from IS NULL OR valid_from < valid_until),
    CONSTRAINT ck_memo_supersede CHECK (
        (superseded_by IS NULL) = (superseded_at IS NULL)),
    CONSTRAINT ck_memo_kind CHECK (kind IS NULL OR kind IN ('FACT', 'EVENT', 'TEMPORARY'))
);

CREATE INDEX idx_memo_superseded_by ON kb_memo (superseded_by);
CREATE INDEX idx_memo_valid_until ON kb_memo (valid_until);

ALTER TABLE kb_document ADD COLUMN ingest_revision integer NOT NULL DEFAULT 0;

ALTER TABLE kb_document DROP CONSTRAINT ck_document_source_type;
ALTER TABLE kb_document ADD CONSTRAINT ck_document_source_type
    CHECK (source_type IN ('UPLOAD', 'WEB', 'MEMO'));

INSERT INTO kb_category (id, name, description, version)
VALUES ('9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e', '备忘',
        '随手记下的备忘：联系人、安排、临时信息等碎片记录，带记录时间和有效期。', 0);
