-- V18: 备忘图片表（20.5，迁移编号 V18：V17 已被备忘物理删除占用，2026-12-10 集成时点顺延）。
-- 一行一张图片，行随 kb_document 行的级联删除自动清掉（20.5：不用单独 DELETE）。
CREATE TABLE kb_memo_image (
    id          uuid PRIMARY KEY,
    document_id uuid NOT NULL REFERENCES kb_document (id) ON DELETE CASCADE,
    seq         integer NOT NULL,
    storage_key varchar(255) NOT NULL,
    mime_type   varchar(64) NOT NULL,
    byte_size   bigint NOT NULL,
    rec_state   varchar(16) NOT NULL DEFAULT 'PENDING',
    rec_text    text,
    rec_edited  boolean NOT NULL DEFAULT false,
    rec_error   varchar(255),
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_memo_image_doc ON kb_memo_image (document_id, seq);
