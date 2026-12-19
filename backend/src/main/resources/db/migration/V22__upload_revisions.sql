-- Keep kb_chunk exclusively current. Revision history is never in the default ANN/keyword candidate set.
ALTER TABLE kb_document ADD COLUMN current_revision integer;
CREATE TABLE kb_file_revision (
    document_id uuid NOT NULL REFERENCES kb_document(id) ON DELETE CASCADE,
    revision integer NOT NULL CHECK (revision > 0),
    id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    parent integer,
    storage_key varchar(128),
    file_name varchar(255),
    file_size bigint,
    content_sha256 char(64),
    mime_type varchar(128),
    ingest_revision integer NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    initial_status varchar(16) NOT NULL,
    PRIMARY KEY(document_id, revision),
    FOREIGN KEY(document_id, parent) REFERENCES kb_file_revision(document_id, revision)
);
CREATE INDEX kb_file_revision_storage ON kb_file_revision(storage_key);
INSERT INTO kb_file_revision(document_id, revision, storage_key, file_name, file_size, content_sha256,
        mime_type, ingest_revision, created_at, initial_status)
SELECT id, 1, storage_key, file_name, file_size, content_sha256, mime_type, published_ingest_revision, created_at, status
FROM kb_document WHERE source_type = 'UPLOAD';
UPDATE kb_document SET current_revision = 1 WHERE source_type = 'UPLOAD';
ALTER TABLE kb_document ADD CONSTRAINT fk_file_current FOREIGN KEY (id, current_revision)
    REFERENCES kb_file_revision(document_id, revision) DEFERRABLE INITIALLY DEFERRED;

CREATE FUNCTION file_initial_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO kb_file_revision(document_id, revision, storage_key, file_name, file_size, content_sha256,
            mime_type, ingest_revision, created_at, initial_status)
    VALUES (NEW.id, 1, NEW.storage_key, NEW.file_name, NEW.file_size, NEW.content_sha256, NEW.mime_type,
            NEW.published_ingest_revision, NEW.created_at, NEW.status);
    UPDATE kb_document SET current_revision = 1 WHERE id = NEW.id;
    RETURN NEW;
END $$;
CREATE TRIGGER file_initial AFTER INSERT ON kb_document FOR EACH ROW
    WHEN (NEW.source_type = 'UPLOAD') EXECUTE FUNCTION file_initial_revision();

CREATE TABLE kb_file_chunk_archive (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL,
    revision integer NOT NULL,
    ingest_revision integer NOT NULL,
    chunk_index integer NOT NULL,
    heading_path varchar(1000),
    content text NOT NULL,
    UNIQUE(document_id, ingest_revision, chunk_index),
    FOREIGN KEY(document_id, revision) REFERENCES kb_file_revision(document_id, revision) ON DELETE CASCADE
);

CREATE TABLE kb_file_attempt (
    document_id uuid NOT NULL REFERENCES kb_document(id) ON DELETE CASCADE,
    request_id uuid NOT NULL,
    category_id uuid NOT NULL,
    baseline integer NOT NULL,
    generation integer NOT NULL,
    file_name varchar(255) NOT NULL,
    content_sha256 char(64) NOT NULL,
    storage_key varchar(128) NOT NULL UNIQUE,
    state text NOT NULL CHECK(state IN ('BUILDING','FAILED','PUBLISHED','UNCHANGED')),
    result_revision integer,
    expires_at timestamptz NOT NULL DEFAULT now() + interval '15 minutes',
    PRIMARY KEY(document_id, request_id)
);
CREATE UNIQUE INDEX file_active_attempt ON kb_file_attempt(document_id) WHERE state = 'BUILDING';

-- A failed or interrupted PUT may have produced an object. Retain a durable cleanup intent.
CREATE TABLE kb_file_cleanup (
    storage_key varchar(128) PRIMARY KEY,
    not_before timestamptz NOT NULL DEFAULT now() + interval '1 hour'
);
CREATE FUNCTION file_queue_cleanup() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.storage_key IS NOT NULL THEN
        INSERT INTO kb_file_cleanup(storage_key) VALUES (OLD.storage_key) ON CONFLICT DO NOTHING;
    END IF;
    RETURN OLD;
END $$;
CREATE TRIGGER file_revision_cleanup AFTER DELETE ON kb_file_revision
    FOR EACH ROW EXECUTE FUNCTION file_queue_cleanup();
CREATE TRIGGER file_attempt_cleanup AFTER DELETE ON kb_file_attempt
    FOR EACH ROW EXECUTE FUNCTION file_queue_cleanup();

-- Record each successful mapping without rewriting the original evidence trail.
CREATE TABLE wiki_file_mapping (
    page_id uuid NOT NULL,
    version integer NOT NULL,
    block_number integer NOT NULL,
    position integer NOT NULL,
    document_id uuid NOT NULL REFERENCES kb_document(id) ON DELETE CASCADE,
    old_generation integer NOT NULL,
    old_chunk uuid NOT NULL,
    new_generation integer NOT NULL,
    new_chunk uuid NOT NULL,
    PRIMARY KEY(page_id,version,block_number,position,new_generation),
    FOREIGN KEY(page_id,version) REFERENCES wiki_version(page_id,version) ON DELETE CASCADE
);
ALTER FUNCTION wiki_rebase_document(uuid, integer) RENAME TO wiki_rebase_legacy;
CREATE FUNCTION wiki_rebase_document(source_id uuid, new_revision integer) RETURNS void
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM kb_document WHERE id = source_id AND source_type = 'UPLOAD') THEN
        PERFORM wiki_rebase_legacy(source_id,new_revision);
        RETURN;
    END IF;
    WITH matches AS (
        SELECT e.page_id, e.version, e.block_number, e.position, e.ingest_revision, e.chunk_id,
               c.id, c.chunk_index, c.content, e.quote, e.quote_start,
               count(*) OVER(PARTITION BY e.page_id,e.version,e.block_number,e.position) AS n
        FROM wiki_evidence e
        JOIN kb_chunk c ON c.document_id = e.document_id AND c.ingest_revision = new_revision
            AND c.heading_path IS NOT DISTINCT FROM e.heading_path
            AND encode(sha256(convert_to(c.content, 'UTF8')), 'hex') = e.content_hash
        JOIN wiki_version v ON (v.page_id,v.version) = (e.page_id,e.version)
        WHERE e.document_id = source_id AND e.ingest_revision <> new_revision AND v.state = 'PUBLISHED'
    ), mapped AS (
        INSERT INTO wiki_file_mapping(page_id,version,block_number,position,document_id,
                old_generation,old_chunk,new_generation,new_chunk)
        SELECT page_id,version,block_number,position,source_id,ingest_revision,chunk_id,new_revision,id
        FROM matches WHERE n = 1 AND substring(content FROM quote_start + 1 FOR length(quote)) = quote
        RETURNING *
    )
    UPDATE wiki_evidence e SET ingest_revision = new_revision, chunk_id = m.new_chunk, chunk_index = c.chunk_index
    FROM mapped m JOIN kb_chunk c ON c.id = m.new_chunk
    WHERE (e.page_id,e.version,e.block_number,e.position) = (m.page_id,m.version,m.block_number,m.position);

    UPDATE wiki_page p SET current_version = NULL, updated_at = now()
    WHERE EXISTS (SELECT 1 FROM wiki_evidence e WHERE e.document_id = source_id AND e.ingest_revision <> new_revision
        AND (e.page_id,e.version) = (p.id,p.current_version));
    UPDATE wiki_version v SET state = 'STALE', embedding = NULL, embedding_model = NULL
    WHERE v.state IN ('REVIEW','PUBLISHED') AND EXISTS (
        SELECT 1 FROM wiki_evidence e WHERE e.document_id = source_id AND e.ingest_revision <> new_revision
        AND (e.page_id,e.version) = (v.page_id,v.version));
    DELETE FROM wiki_task WHERE document_id = source_id AND ingest_revision <> new_revision;
END $$;

-- Resolve by immutable chunk identity. Unprovable legacy snapshots never point to a newer file.
CREATE VIEW kb_chat_file_source AS
SELECT c.message_id, c.rank, d.category_id AS file_category,
       CASE WHEN b.session_id IS NULL THEN NULL WHEN k.id IS NOT NULL THEN d.current_revision
            ELSE a.revision END AS file_revision,
       CASE WHEN b.session_id IS NULL THEN 'UNAVAILABLE' WHEN k.id IS NOT NULL THEN 'CURRENT'
            WHEN a.id IS NOT NULL THEN 'HISTORICAL' ELSE 'UNAVAILABLE' END AS file_state
FROM chat_citation c JOIN chat_message m ON m.id = c.message_id
LEFT JOIN kb_document d ON d.id = c.document_id AND d.source_type = 'UPLOAD'
LEFT JOIN chat_session_category b ON b.session_id = m.session_id AND b.category_id = d.category_id
LEFT JOIN kb_chunk k ON k.id = c.chunk_id AND k.document_id = d.id AND k.category_id = d.category_id
    AND k.ingest_revision = d.published_ingest_revision
LEFT JOIN kb_file_chunk_archive a ON a.id = c.chunk_id AND a.document_id = d.id
WHERE c.source_type = 'UPLOAD' OR (c.source_type IS NULL AND (d.id IS NOT NULL
    OR NOT EXISTS (SELECT 1 FROM kb_document old WHERE old.id = c.document_id)));
