CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE document_chunks (
    id           BIGSERIAL   PRIMARY KEY,
    document_id  UUID        NOT NULL,
    chunk_index  INT         NOT NULL,
    content      TEXT        NOT NULL,
    token_count  INT         NOT NULL,
    page_start   INT,
    page_end     INT,
    embedding    vector(768) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT document_chunks_document_fk  FOREIGN KEY (document_id) REFERENCES documents (id) ON DELETE CASCADE,
    CONSTRAINT document_chunks_index_unique UNIQUE (document_id, chunk_index),
    CONSTRAINT document_chunks_index_check  CHECK (chunk_index >= 0),
    CONSTRAINT document_chunks_pages_check  CHECK (page_start IS NULL OR page_end >= page_start)
);

CREATE INDEX idx_document_chunks_embedding
    ON document_chunks USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64);
