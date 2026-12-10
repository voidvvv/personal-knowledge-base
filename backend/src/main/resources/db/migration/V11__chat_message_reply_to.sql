-- 聊天轮次显式关联（docs/05 §2.6）：助手消息记录它回答的是哪条用户消息。
-- 历史行没有关联（NULL），读取时回退到相邻配对；新写入的轮次按显式关联配对，
-- 同一会话里并发/乱序完成也不会把问答配错。
ALTER TABLE chat_message ADD COLUMN reply_to_message_id uuid;

ALTER TABLE chat_message ADD CONSTRAINT fk_message_reply_to FOREIGN KEY (reply_to_message_id)
    REFERENCES chat_message (id) ON DELETE SET NULL;

CREATE INDEX idx_message_reply_to ON chat_message (reply_to_message_id);
