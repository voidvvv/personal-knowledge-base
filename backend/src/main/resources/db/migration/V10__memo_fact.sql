-- 最小可用的事实版本（docs/05 §2.4）：一条备忘可挂多条独立事实，按业务生效时间追加版本。
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE kb_memo_fact (
    id              uuid         NOT NULL,
    document_id     uuid         NOT NULL,
    category_id     uuid         NOT NULL,
    subject_key     varchar(200) NOT NULL,
    attribute_key   varchar(100) NOT NULL,
    value_type      varchar(16)  NOT NULL,
    value_text      text         NOT NULL,
    valid_from      timestamptz  NOT NULL,
    valid_until     timestamptz,
    recorded_at     timestamptz  NOT NULL DEFAULT now(),
    source_revision integer      NOT NULL DEFAULT 0,
    evidence_start  integer      NOT NULL DEFAULT 0,
    evidence_end    integer,
    evidence_text   text,
    status          varchar(16)  NOT NULL DEFAULT 'CANDIDATE',
    superseded_by   uuid,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_memo_fact PRIMARY KEY (id),
    CONSTRAINT fk_memo_fact_document FOREIGN KEY (document_id)
        REFERENCES kb_document (id) ON DELETE CASCADE,
    CONSTRAINT fk_memo_fact_category FOREIGN KEY (category_id)
        REFERENCES kb_category (id) ON DELETE CASCADE,
    CONSTRAINT fk_memo_fact_superseded_by FOREIGN KEY (superseded_by)
        REFERENCES kb_memo_fact (id) ON DELETE SET NULL,
    CONSTRAINT ck_memo_fact_valid_until CHECK (
        valid_until IS NULL OR valid_from < valid_until),
    CONSTRAINT ck_memo_fact_value_type CHECK (
        value_type IN ('TEXT', 'PHONE', 'NUMBER', 'DATE', 'BOOLEAN')),
    CONSTRAINT ck_memo_fact_status CHECK (
        status IN ('CANDIDATE', 'CONFIRMED', 'RETRACTED')),
    CONSTRAINT ck_memo_fact_evidence CHECK (
        evidence_end IS NULL OR evidence_end >= evidence_start)
);

-- 已确认的单值属性：同一知识库、同一对象、同一属性的有效区间不得重叠（左闭右开）。
ALTER TABLE kb_memo_fact ADD CONSTRAINT ex_memo_fact_single_value EXCLUDE USING gist (
    category_id   WITH =,
    subject_key   WITH =,
    attribute_key WITH =,
    tstzrange(valid_from, valid_until, '[)') WITH &&
) WHERE (status = 'CONFIRMED');

CREATE INDEX idx_memo_fact_document ON kb_memo_fact (document_id, created_at);
CREATE INDEX idx_memo_fact_lookup
    ON kb_memo_fact (category_id, subject_key, attribute_key, valid_from DESC);
