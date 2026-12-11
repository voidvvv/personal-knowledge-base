-- V19: 图片识别队列的前向增列（里程碑六，docs/02 §17.9/§20.5；docs/06 §2.1/§2.5）。
-- V1–V18 一律不改：只给 V18 已有的 kb_memo_image 增加排队认领/尝试/退避所需的列。
--
-- 状态机：PENDING（待识别）→ PROCESSING（已认领、识别中）→ DONE / FAILED；
-- DISABLED 表示这条备忘的识别开关关着（已有 rec_text 保留）。
-- rec_claim_token 是这一次认领的凭据：识别完成、失败、被人工改文字、被开关关闭时都会清掉，
-- 因此删除/编辑/关闭之后迟到的识别结果条件更新 0 行，不会覆盖用户当前数据。
ALTER TABLE kb_memo_image
    ADD COLUMN rec_attempts      integer     NOT NULL DEFAULT 0,
    ADD COLUMN rec_claim_token   uuid,
    ADD COLUMN rec_claimed_at    timestamptz,
    ADD COLUMN rec_next_retry_at timestamptz;

-- 识别状态只允许这五个值；V18 的存量行只有 PENDING，能直接通过校验。
ALTER TABLE kb_memo_image
    ADD CONSTRAINT ck_memo_image_rec_state
    CHECK (rec_state IN ('PENDING', 'PROCESSING', 'DONE', 'FAILED', 'DISABLED'));

-- 队列巡检：按时限重置认领超时的图片、按状态找待识别图片。
CREATE INDEX idx_memo_image_recognition
    ON kb_memo_image (rec_state, rec_next_retry_at);

-- 孤儿图片清扫要按存储键判断引用；单列索引让「这个文件是否还有行」是索引查找。
CREATE INDEX idx_memo_image_storage_key
    ON kb_memo_image (storage_key);
