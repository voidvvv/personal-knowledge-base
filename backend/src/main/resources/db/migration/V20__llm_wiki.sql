CREATE TABLE wiki_policy (
    category_id uuid PRIMARY KEY REFERENCES kb_category(id) ON DELETE CASCADE,
    enabled boolean NOT NULL DEFAULT false,
    auto_compile boolean NOT NULL DEFAULT false,
    auto_publish boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE wiki_lint_run (
    category_id uuid PRIMARY KEY REFERENCES wiki_policy(category_id) ON DELETE CASCADE,
    checked_at timestamptz NOT NULL,
    pages_checked integer NOT NULL,
    issue_count integer NOT NULL
);

CREATE TABLE wiki_page (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    category_id uuid NOT NULL REFERENCES wiki_policy(category_id) ON DELETE CASCADE,
    slug varchar(140) NOT NULL,
    current_version integer,
    last_version integer NOT NULL DEFAULT 0,
    protected boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (category_id, slug)
);

CREATE TABLE wiki_task (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    category_id uuid NOT NULL REFERENCES wiki_policy(category_id) ON DELETE CASCADE,
    document_id uuid NOT NULL REFERENCES kb_document(id) ON DELETE CASCADE,
    ingest_revision integer NOT NULL,
    state varchar(12) NOT NULL DEFAULT 'PENDING'
        CHECK (state IN ('PENDING', 'RUNNING', 'DONE', 'FAILED')),
    attempts integer NOT NULL DEFAULT 0,
    automatic boolean NOT NULL DEFAULT false,
    try_after timestamptz NOT NULL DEFAULT now(),
    lease uuid,
    expires_at timestamptz,
    error_message text,
    model varchar(100),
    prompt_tokens integer,
    completion_tokens integer,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (document_id, ingest_revision)
);

CREATE INDEX wiki_task_ready ON wiki_task (state, try_after);
CREATE INDEX wiki_task_category ON wiki_task (category_id, created_at DESC);

CREATE TABLE wiki_version (
    page_id uuid NOT NULL REFERENCES wiki_page(id) ON DELETE CASCADE,
    version integer NOT NULL,
    base_version integer,
    state varchar(12) NOT NULL CHECK (state IN ('REVIEW', 'PUBLISHED', 'REJECTED', 'STALE')),
    origin varchar(12) NOT NULL CHECK (origin IN ('COMPILE', 'MANUAL', 'CHAT', 'ROLLBACK')),
    page_type varchar(12) NOT NULL CHECK (page_type IN ('INDEX', 'CONCEPT', 'ENTITY', 'GUIDE', 'DECISION', 'SYNTHESIS')),
    title varchar(255) NOT NULL,
    markdown text NOT NULL,
    blocks jsonb NOT NULL,
    aliases text[] NOT NULL DEFAULT '{}',
    warnings text[] NOT NULL DEFAULT '{}',
    conflicts text[] NOT NULL DEFAULT '{}',
    embedding vector(1024),
    embedding_model varchar(64),
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    PRIMARY KEY (page_id, version)
);

CREATE INDEX wiki_version_review ON wiki_version (created_at DESC) WHERE state = 'REVIEW';

CREATE TABLE wiki_evidence (
    page_id uuid NOT NULL,
    version integer NOT NULL,
    block_number integer NOT NULL,
    position integer NOT NULL,
    document_id uuid NOT NULL REFERENCES kb_document(id) ON DELETE CASCADE,
    ingest_revision integer NOT NULL,
    chunk_id uuid NOT NULL,
    heading_path varchar(1000),
    chunk_index integer NOT NULL,
    content_hash char(64) NOT NULL,
    quote text NOT NULL,
    quote_start integer NOT NULL CHECK (quote_start >= 0),
    PRIMARY KEY (page_id, version, block_number, position),
    FOREIGN KEY (page_id, version) REFERENCES wiki_version(page_id, version) ON DELETE CASCADE
);

CREATE INDEX wiki_evidence_document ON wiki_evidence(document_id, ingest_revision);

CREATE TABLE wiki_link (
    page_id uuid NOT NULL,
    version integer NOT NULL,
    target varchar(140) NOT NULL,
    PRIMARY KEY (page_id, version, target),
    FOREIGN KEY (page_id, version) REFERENCES wiki_version(page_id, version) ON DELETE CASCADE
);

CREATE INDEX wiki_link_target ON wiki_link(target);

CREATE TABLE wiki_chat_capture (
    message_id uuid NOT NULL REFERENCES chat_message(id) ON DELETE CASCADE,
    category_id uuid NOT NULL REFERENCES wiki_policy(category_id) ON DELETE CASCADE,
    page_id uuid NOT NULL,
    version integer NOT NULL,
    PRIMARY KEY (message_id, category_id),
    FOREIGN KEY (page_id, version) REFERENCES wiki_version(page_id, version) ON DELETE CASCADE
);

-- Shared current visibility boundary for the Java application and the read-only MCP role.
CREATE VIEW wiki_visible_page AS
SELECT p.id, p.category_id, p.slug, p.updated_at, v.version,
       v.page_type, v.title, v.markdown, v.aliases, v.warnings, v.published_at,
       v.embedding, v.embedding_model
FROM wiki_page p
JOIN wiki_policy policy ON policy.category_id = p.category_id AND policy.enabled
JOIN wiki_version v ON (v.page_id, v.version) = (p.id, p.current_version) AND v.state = 'PUBLISHED';

CREATE VIEW wiki_visible_evidence AS
SELECT e.page_id, e.version, e.block_number, e.position, e.document_id, e.ingest_revision, e.chunk_id,
       e.heading_path, e.chunk_index, e.content_hash, e.quote, e.quote_start,
       coalesce(d.published_title, d.title) AS document_title
FROM wiki_evidence e
JOIN wiki_visible_page p ON (p.id, p.version) = (e.page_id, e.version)
JOIN kb_document d ON d.id = e.document_id AND d.source_type <> 'MEMO'
    AND d.published_ingest_revision = e.ingest_revision AND d.category_id = p.category_id
JOIN kb_chunk c ON c.id = e.chunk_id AND c.document_id = d.id AND c.ingest_revision = e.ingest_revision;

CREATE VIEW wiki_visible_link AS
SELECT DISTINCT a.id AS page_id, b.id AS target_id, a.category_id,
       a.slug AS page_slug, a.title AS page_title, b.slug AS target_slug, b.title AS target_title
FROM wiki_visible_page a
JOIN wiki_link l ON (l.page_id, l.version) = (a.id, a.version)
JOIN wiki_visible_page b ON b.category_id = a.category_id
    AND (b.slug = l.target OR l.target = ANY(b.aliases));

CREATE VIEW wiki_visible_issue AS
SELECT p.id AS page_id, p.category_id, p.slug, p.title, p.version, warning AS message
FROM wiki_visible_page p CROSS JOIN LATERAL unnest(p.warnings) warning
WHERE warning NOT LIKE '未找到链接目标 %'
UNION ALL
SELECT p.id, p.category_id, p.slug, p.title, p.version, '未找到链接目标 ' || l.target
FROM wiki_visible_page p JOIN wiki_link l ON (l.page_id, l.version) = (p.id, p.version)
WHERE NOT EXISTS (
    SELECT 1 FROM wiki_visible_page target WHERE target.category_id = p.category_id
        AND (target.slug = l.target OR l.target = ANY(target.aliases))
);

CREATE VIEW wiki_visible_change AS
SELECT p.id AS page_id, p.category_id, p.slug, v.title, v.version, v.origin, v.published_at
FROM wiki_visible_page p
JOIN wiki_version v ON v.page_id = p.id
WHERE v.state = 'PUBLISHED';

CREATE FUNCTION wiki_purge_document(source_id uuid) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    affected uuid[];
BEGIN
    SELECT array_agg(DISTINCT page_id) INTO affected FROM wiki_evidence WHERE document_id = source_id;
    UPDATE wiki_page p SET current_version = NULL, updated_at = now()
    WHERE EXISTS (
        SELECT 1 FROM wiki_evidence e
        WHERE e.document_id = source_id AND (e.page_id, e.version) = (p.id, p.current_version)
    );
    DELETE FROM wiki_version v WHERE EXISTS (
        SELECT 1 FROM wiki_evidence e
        WHERE e.document_id = source_id AND (e.page_id, e.version) = (v.page_id, v.version)
    );
    DELETE FROM wiki_page p WHERE p.id = ANY(affected)
        AND NOT EXISTS (SELECT 1 FROM wiki_version v WHERE v.page_id = p.id);
    DELETE FROM wiki_task WHERE document_id = source_id;
END
$$;

CREATE FUNCTION wiki_rebase_document(source_id uuid, new_revision integer) RETURNS void
LANGUAGE plpgsql AS $$
BEGIN
    -- A page can keep the published text when the new revision still contains every cited block.
    WITH rebase AS (
        SELECT e.page_id, e.version, e.block_number, e.position, c.id, c.heading_path, c.chunk_index
        FROM wiki_evidence e
        CROSS JOIN LATERAL (
            SELECT candidate.id, candidate.heading_path, candidate.chunk_index
            FROM kb_chunk candidate
            WHERE candidate.document_id = source_id AND candidate.ingest_revision = new_revision
                AND candidate.heading_path IS NOT DISTINCT FROM e.heading_path
                AND encode(sha256(convert_to(candidate.content, 'UTF8')), 'hex') = e.content_hash
            ORDER BY (candidate.chunk_index = e.chunk_index) DESC, candidate.chunk_index
            LIMIT 1
        ) c
        WHERE e.document_id = source_id AND e.ingest_revision <> new_revision
    )
    UPDATE wiki_evidence e
    SET ingest_revision = new_revision, chunk_id = r.id, heading_path = r.heading_path, chunk_index = r.chunk_index
    FROM rebase r
    WHERE (e.page_id, e.version, e.block_number, e.position) = (r.page_id, r.version, r.block_number, r.position);

    UPDATE wiki_page p SET current_version = NULL, updated_at = now()
    WHERE EXISTS (
        SELECT 1 FROM wiki_evidence e WHERE e.document_id = source_id AND e.ingest_revision <> new_revision
        AND (e.page_id, e.version) = (p.id, p.current_version)
    );
    UPDATE wiki_version v SET state = 'STALE', embedding = NULL, embedding_model = NULL
    WHERE EXISTS (
        SELECT 1 FROM wiki_evidence e WHERE e.document_id = source_id AND e.ingest_revision <> new_revision
        AND (e.page_id, e.version) = (v.page_id, v.version)
    );
    DELETE FROM wiki_task WHERE document_id = source_id AND ingest_revision <> new_revision;
END
$$;

CREATE FUNCTION wiki_document_changed() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM wiki_purge_document(OLD.id);
        RETURN OLD;
    END IF;
    IF NEW.source_type = 'MEMO' THEN
        RETURN NEW;
    END IF;
    IF NEW.category_id IS DISTINCT FROM OLD.category_id THEN
        PERFORM wiki_purge_document(NEW.id);
    ELSIF NEW.published_ingest_revision IS DISTINCT FROM OLD.published_ingest_revision THEN
        PERFORM wiki_rebase_document(NEW.id, NEW.published_ingest_revision);
    END IF;
    IF NEW.status = 'READY' AND (OLD.status <> 'READY'
        OR NEW.published_ingest_revision IS DISTINCT FROM OLD.published_ingest_revision) THEN
        INSERT INTO wiki_task(category_id, document_id, ingest_revision, automatic)
        SELECT NEW.category_id, NEW.id, NEW.published_ingest_revision, true
        FROM wiki_policy policy
        WHERE policy.category_id = NEW.category_id AND policy.enabled AND policy.auto_compile
        ON CONFLICT (document_id, ingest_revision) DO NOTHING;
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER wiki_document_update AFTER UPDATE OF status, category_id, ingest_revision, published_ingest_revision
ON kb_document FOR EACH ROW EXECUTE FUNCTION wiki_document_changed();

CREATE TRIGGER wiki_document_delete BEFORE DELETE ON kb_document
FOR EACH ROW WHEN (OLD.source_type <> 'MEMO') EXECUTE FUNCTION wiki_document_changed();
