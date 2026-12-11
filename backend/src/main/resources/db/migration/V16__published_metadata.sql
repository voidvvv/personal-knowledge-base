-- 已发布版本的元数据快照（docs/05 §2.9 复审阻塞项 2）：
-- 正文切片的发布边界只保护了 k.content，检索的标题/版本/发生时间/有效期仍从
-- 已写入草稿的 d/m 读，编辑中或失败后旧切片会被新元数据错误标记。
-- 这里把随版本发布的元数据与 published_ingest_revision 对齐保存：
--   * published_title / published_version 对所有来源生效；
--   * published_memo_* 只对备忘生效（普通文档为空）。
-- `updateValidity` / `invalidate` 这类显式有效期操作会同时改这两列，保持“立即生效”。
ALTER TABLE kb_document ADD COLUMN published_title varchar(255);
ALTER TABLE kb_document ADD COLUMN published_version integer;
ALTER TABLE kb_document ADD COLUMN published_memo_kind varchar(16);
ALTER TABLE kb_document ADD COLUMN published_memo_valid_from timestamptz;
ALTER TABLE kb_document ADD COLUMN published_memo_valid_until timestamptz;
ALTER TABLE kb_document ADD COLUMN published_memo_occurred_at timestamptz;

-- 已有 READY 行回填为当前标题/版本；备忘再回填有效期与事件时间。
-- 迁移瞬间正处于 PENDING/PROCESSING 的编辑行没有可靠的旧元数据，保持为空，
-- 读取侧用 COALESCE 回退到当前值（只影响迁移前已在编辑中的极少数行）。
UPDATE kb_document d
SET published_title = d.title, published_version = d.version
WHERE d.status = 'READY';

UPDATE kb_document d
SET published_memo_kind = m.kind,
    published_memo_valid_from = m.valid_from,
    published_memo_valid_until = m.valid_until,
    published_memo_occurred_at = m.occurred_at
FROM kb_memo m
WHERE m.document_id = d.id AND d.status = 'READY';
