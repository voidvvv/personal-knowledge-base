-- 前提：数据库已安装 pgvector 扩展（镜像 pgvector/pgvector 自带）
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE kb_category (
    id           uuid         NOT NULL,
    name         varchar(64)  NOT NULL,
    description  varchar(500),
    version      integer      NOT NULL DEFAULT 0,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_category PRIMARY KEY (id),
    CONSTRAINT uk_category_name UNIQUE (name),
    CONSTRAINT ck_category_name CHECK (name = btrim(name) AND length(name) > 0)
);

CREATE TABLE kb_document (
    id                    uuid          NOT NULL,
    category_id           uuid          NOT NULL,
    source_type           varchar(8)    NOT NULL,
    title                 varchar(255)  NOT NULL,
    status                varchar(16)   NOT NULL,
    error_code            varchar(64),
    error_message         varchar(1000),
    file_name             varchar(255),
    file_extension        varchar(16),
    mime_type             varchar(128),
    file_size             bigint,
    storage_key           varchar(128),
    content_sha256        char(64),
    source_url            text,
    final_url             text,
    char_count            integer       NOT NULL DEFAULT 0,
    chunk_count           integer       NOT NULL DEFAULT 0,
    embedding_model       varchar(64),
    embedding_dimensions  integer,
    processing_attempts   integer       NOT NULL DEFAULT 0,
    version               integer       NOT NULL DEFAULT 0,
    created_at            timestamptz   NOT NULL DEFAULT now(),
    updated_at            timestamptz   NOT NULL DEFAULT now(),
    processed_at          timestamptz,
    CONSTRAINT pk_document PRIMARY KEY (id),
    CONSTRAINT fk_document_category FOREIGN KEY (category_id)
        REFERENCES kb_category (id) ON DELETE CASCADE,
    CONSTRAINT ck_document_source_type CHECK (source_type IN ('UPLOAD', 'WEB')),
    CONSTRAINT ck_document_status CHECK (status IN ('PENDING', 'PROCESSING', 'READY', 'FAILED')),
    CONSTRAINT ck_document_upload CHECK (
        source_type <> 'UPLOAD'
        OR (file_name IS NOT NULL AND storage_key IS NOT NULL AND content_sha256 IS NOT NULL)),
    CONSTRAINT ck_document_web CHECK (source_type <> 'WEB' OR source_url IS NOT NULL)
);

CREATE UNIQUE INDEX uk_document_web_url
    ON kb_document (category_id, source_url)
    WHERE source_type = 'WEB';

CREATE INDEX idx_document_category_created
    ON kb_document (category_id, created_at DESC, id);

CREATE INDEX idx_document_status_updated
    ON kb_document (status, updated_at);

CREATE TABLE kb_document_text (
    document_id  uuid         NOT NULL,
    content      text         NOT NULL,
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_document_text PRIMARY KEY (document_id),
    CONSTRAINT fk_document_text_document FOREIGN KEY (document_id)
        REFERENCES kb_document (id) ON DELETE CASCADE
);

CREATE TABLE kb_chunk (
    id               uuid          NOT NULL,
    document_id      uuid          NOT NULL,
    category_id      uuid          NOT NULL,
    chunk_index      integer       NOT NULL,
    heading_path     varchar(1000),
    content          text          NOT NULL,
    char_count       integer       NOT NULL,
    embedding        vector(1024)  STORAGE PLAIN NOT NULL,
    embedding_model  varchar(64)   NOT NULL,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT pk_chunk PRIMARY KEY (id),
    CONSTRAINT fk_chunk_document FOREIGN KEY (document_id)
        REFERENCES kb_document (id) ON DELETE CASCADE,
    CONSTRAINT fk_chunk_category FOREIGN KEY (category_id)
        REFERENCES kb_category (id) ON DELETE CASCADE,
    CONSTRAINT uk_chunk_document_index UNIQUE (document_id, chunk_index)
);

CREATE INDEX idx_chunk_category ON kb_chunk (category_id);

CREATE INDEX idx_chunk_embedding_hnsw
    ON kb_chunk USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64);

CREATE TABLE chat_session (
    id           uuid          NOT NULL,
    category_id  uuid          NOT NULL,
    title        varchar(100)  NOT NULL,
    created_at   timestamptz   NOT NULL DEFAULT now(),
    updated_at   timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT pk_session PRIMARY KEY (id),
    CONSTRAINT fk_session_category FOREIGN KEY (category_id)
        REFERENCES kb_category (id) ON DELETE CASCADE
);

CREATE INDEX idx_session_category_updated
    ON chat_session (category_id, updated_at DESC, id);

CREATE TABLE chat_message (
    id                 uuid           NOT NULL,
    session_id         uuid           NOT NULL,
    role               varchar(16)    NOT NULL,
    content            text           NOT NULL,
    status             varchar(16)    NOT NULL,
    error_message      varchar(1000),
    model              varchar(64),
    prompt_tokens      integer,
    completion_tokens  integer,
    created_at         timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT pk_message PRIMARY KEY (id),
    CONSTRAINT fk_message_session FOREIGN KEY (session_id)
        REFERENCES chat_session (id) ON DELETE CASCADE,
    CONSTRAINT ck_message_role CHECK (role IN ('USER', 'ASSISTANT')),
    CONSTRAINT ck_message_status CHECK (status IN ('COMPLETE', 'ABORTED', 'ERROR'))
);

CREATE INDEX idx_message_session_created
    ON chat_message (session_id, created_at, id);

CREATE TABLE chat_citation (
    message_id      uuid          NOT NULL,
    rank            smallint      NOT NULL,
    chunk_id        uuid          NOT NULL,
    document_id     uuid          NOT NULL,
    document_title varchar(255)  NOT NULL,
    chunk_index     integer       NOT NULL,
    content         text          NOT NULL,
    similarity      real          NOT NULL,
    CONSTRAINT pk_citation PRIMARY KEY (message_id, rank),
    CONSTRAINT fk_citation_message FOREIGN KEY (message_id)
        REFERENCES chat_message (id) ON DELETE CASCADE
);
