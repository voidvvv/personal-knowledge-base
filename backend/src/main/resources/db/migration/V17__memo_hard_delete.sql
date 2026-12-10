CREATE TABLE kb_deleted_memo (
    document_id uuid PRIMARY KEY,
    superseded_by uuid,
    superseded_at timestamptz,
    deleted_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE kb_deleted_memo_fact (
    fact_id uuid PRIMARY KEY,
    document_id uuid NOT NULL REFERENCES kb_deleted_memo (document_id),
    valid_from timestamptz NOT NULL,
    valid_until timestamptz,
    recorded_at timestamptz NOT NULL,
    status varchar(16) NOT NULL,
    superseded_by uuid,
    replacement_effective boolean NOT NULL
);

-- The target can now be a live row or a deleted identity. Application writes
-- validate live targets under the knowledge-base lock.
ALTER TABLE kb_memo DROP CONSTRAINT fk_memo_superseded_by;
ALTER TABLE kb_memo_fact DROP CONSTRAINT fk_memo_fact_superseded_by;
ALTER TABLE kb_memo_fact_revision DROP CONSTRAINT fk_memo_fact_revision_fact;

CREATE FUNCTION delete_memo_document(target uuid) RETURNS boolean
LANGUAGE plpgsql AS $$
DECLARE
    published integer;
BEGIN
    SELECT d.published_version INTO published
    FROM kb_document d WHERE d.id = target AND d.source_type = 'MEMO'
    FOR UPDATE;
    IF NOT FOUND THEN
        RETURN false;
    END IF;

    INSERT INTO kb_deleted_memo (document_id, superseded_by, superseded_at)
    SELECT document_id, superseded_by, superseded_at FROM kb_memo WHERE document_id = target;

    INSERT INTO kb_deleted_memo_fact (fact_id, document_id, valid_from, valid_until,
        recorded_at, status, superseded_by, replacement_effective)
    SELECT id, document_id, valid_from, valid_until, recorded_at, status, superseded_by,
           COALESCE(source_revision <= published, false)
    FROM kb_memo_fact WHERE document_id = target;

    UPDATE chat_citation SET content = '', document_title = '已删除的备忘'
    WHERE document_id = target;

    DELETE FROM kb_document WHERE id = target;
    RETURN true;
END;
$$;

DO $$
DECLARE
    archived_id uuid;
BEGIN
    FOR archived_id IN SELECT document_id FROM kb_memo
        WHERE archived_at IS NOT NULL OR purged_at IS NOT NULL ORDER BY document_id
    LOOP
        PERFORM delete_memo_document(archived_id);
    END LOOP;
END;
$$;

DROP TABLE kb_memo_revision;
ALTER TABLE kb_memo DROP COLUMN archived_at, DROP COLUMN purged_at;
