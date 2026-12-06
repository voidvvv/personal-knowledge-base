-- v2 16.5/16.8：MCP 访问令牌表与调用日志表（M3 交付，02·16.15 V3 行）。
-- 令牌表只存 SHA-256 哈希（64 位十六进制小写），明文只在签发时交付本人一次；
-- 调用日志表由 MCP 服务异步写入，主应用仅做过期清理（16.8 保留期，见 24 章清理任务）。
CREATE TABLE kb_mcp_token (
    id          uuid         NOT NULL,
    token_hash  char(64)     NOT NULL,
    label       varchar(64)  NOT NULL,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    revoked_at  timestamptz,
    CONSTRAINT pk_mcp_token PRIMARY KEY (id),
    CONSTRAINT uk_mcp_token_hash UNIQUE (token_hash)
);

CREATE TABLE kb_mcp_call_log (
    id               uuid         NOT NULL,
    token_label      varchar(64)  NOT NULL,
    tool_name        varchar(64)  NOT NULL,
    status           varchar(16)  NOT NULL,
    duration_ms      integer      NOT NULL,
    error_code       varchar(64),
    error_message    varchar(500),
    question_snippet varchar(200),
    created_at       timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_mcp_call_log PRIMARY KEY (id)
);

CREATE INDEX idx_mcp_call_log_created ON kb_mcp_call_log (created_at DESC);
