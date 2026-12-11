-- 文档修订与业务版本解耦（docs/05 §2.3 评审批次）：
-- 追加业务版本（APPEND）与正文纠错（CORRECTION）都会在旧条上留修订行，
-- 两者可能落在同一个 (document_id, version) 上；业务版本号不再承担修订键。
-- 修订行改用独立的 revision_no（全局自增，按文档内唯一），老数据自动回填。
ALTER TABLE kb_memo_revision DROP CONSTRAINT uk_memo_revision_document_version;

ALTER TABLE kb_memo_revision ADD COLUMN revision_no bigint GENERATED ALWAYS AS IDENTITY;

CREATE UNIQUE INDEX uk_memo_revision_document_revision_no
    ON kb_memo_revision (document_id, revision_no);

CREATE INDEX idx_memo_revision_document_revision
    ON kb_memo_revision (document_id, revision_no DESC);
