CREATE TABLE documents (
    id                UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    filename          TEXT        NOT NULL,
    file_type         TEXT        NOT NULL,
    size_bytes        BIGINT      NOT NULL,
    content_hash      CHAR(64)    NOT NULL,
    content           BYTEA       NOT NULL,
    status            TEXT        NOT NULL DEFAULT 'UPLOADED',
    attempt_count     INT         NOT NULL DEFAULT 0,
    lease_token       UUID,
    lease_expires_at  TIMESTAMPTZ,
    next_retry_at     TIMESTAMPTZ,
    last_error        TEXT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT documents_content_hash_unique UNIQUE (content_hash),
    CONSTRAINT documents_file_type_check     CHECK (file_type IN ('PDF', 'MARKDOWN', 'TEXT')),
    CONSTRAINT documents_status_check        CHECK (status IN ('UPLOADED', 'PARSING', 'CHUNKING', 'EMBEDDING', 'READY', 'FAILED', 'DEAD')),
    CONSTRAINT documents_size_check          CHECK (size_bytes >= 0),
    CONSTRAINT documents_attempt_check       CHECK (attempt_count >= 0),
    CONSTRAINT documents_lease_check         CHECK ((lease_token IS NULL) = (lease_expires_at IS NULL))
);

CREATE INDEX idx_documents_pending ON documents (next_retry_at, created_at) WHERE status IN ('UPLOADED', 'FAILED');
CREATE INDEX idx_documents_leased  ON documents (lease_expires_at)          WHERE status IN ('PARSING', 'CHUNKING', 'EMBEDDING');
