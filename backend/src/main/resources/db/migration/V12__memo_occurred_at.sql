-- 事件时间（docs/05 §8 补齐）：备忘可单独记“事情发生在什么时候”，与记录时间/业务有效时间分开。
-- 老数据为空表示未知，事件查询不会把空值当成匹配；有效时间仍由 valid_from/valid_until 表达。
ALTER TABLE kb_memo ADD COLUMN occurred_at timestamptz;

CREATE INDEX idx_memo_occurred_at ON kb_memo (occurred_at);
