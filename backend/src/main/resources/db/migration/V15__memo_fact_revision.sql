-- 事实区间的记录时刻历史（docs/05 §2.4 评审批次）：
-- 关闭旧区间、确认、撤销都会改写 kb_memo_fact 的区间/状态；为了回答
-- “在某个记录时刻，系统当时认可的是哪一段区间”，把每次变更的前后值留一行。
-- asOfRecorded 查询取“记录时刻晚于视角的第一条修订”的 previous_* 作为当时状态；
-- 迁移前的历史没有这些修订行，只能按当前值近似（边界见 docs/05 §3）。
CREATE TABLE kb_memo_fact_revision (
    id                     uuid         NOT NULL,
    revision_no            bigint       GENERATED ALWAYS AS IDENTITY,
    fact_id                uuid         NOT NULL,
    document_id            uuid         NOT NULL,
    action                 varchar(16)  NOT NULL,
    previous_valid_from    timestamptz  NOT NULL,
    previous_valid_until   timestamptz,
    previous_status        varchar(16)  NOT NULL,
    previous_superseded_by uuid,
    new_valid_from         timestamptz  NOT NULL,
    new_valid_until        timestamptz,
    new_status             varchar(16)  NOT NULL,
    new_superseded_by      uuid,
    recorded_at            timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_memo_fact_revision PRIMARY KEY (id),
    CONSTRAINT uk_memo_fact_revision_no UNIQUE (revision_no),
    CONSTRAINT fk_memo_fact_revision_fact FOREIGN KEY (fact_id)
        REFERENCES kb_memo_fact (id) ON DELETE CASCADE,
    CONSTRAINT ck_memo_fact_revision_action CHECK (
        action IN ('CONFIRM', 'CLOSE', 'RETRACT')),
    CONSTRAINT ck_memo_fact_revision_previous_status CHECK (
        previous_status IN ('CANDIDATE', 'CONFIRMED', 'RETRACTED')),
    CONSTRAINT ck_memo_fact_revision_new_status CHECK (
        new_status IN ('CANDIDATE', 'CONFIRMED', 'RETRACTED')),
    CONSTRAINT ck_memo_fact_revision_previous_until CHECK (
        previous_valid_until IS NULL OR previous_valid_from < previous_valid_until),
    CONSTRAINT ck_memo_fact_revision_new_until CHECK (
        new_valid_until IS NULL OR new_valid_from < new_valid_until)
);

CREATE INDEX idx_memo_fact_revision_fact ON kb_memo_fact_revision (fact_id, revision_no);
CREATE INDEX idx_memo_fact_revision_recorded ON kb_memo_fact_revision (recorded_at);
