# Codebase context

Quick reference for working in this repository. `PRD.md` is the product contract, `SPEC.md` the engineering spec (decisions D1–D12, engineering calls A1–A14, task plan), and `CLAUDE.md` the coding and commit rules.

## Stack

Java 21, Spring Boot 4.2.1 (Web MVC, JDBC, Flyway, Validation), PostgreSQL 17 + pgvector 1.0, Maven Wrapper, JUnit 5 + Testcontainers + WireMock. AI through any OpenAI-compatible API (Ollama by default).

## Packages (`src/main/java/com/docqa`)

| Package | Contents |
|---|---|
| `com.docqa` | `DocqaApplication`: sets the JVM to UTC, then starts Spring |
| `config` | `DocQaProperties` (all `docqa.*` settings, validated at startup), `ApiKeyFilterConfig`, `AiClientConfig` |
| `security` | `ApiKeyFilter`: checks `X-API-Key` on every request before anything else runs |
| `error` | `ApiException` (status + PRD message) and its subclasses; `GlobalExceptionHandler` turns every error into `{"error": "..."}` |
| `document` | Upload and status: `DocumentController`, `DocumentService`, `DocumentRepository`, `FileTypeDetector`, `ContentHasher`, row records and enums |
| `ai` | `EmbeddingClient`, `ChatClient`, `OpenAiCompatibleClient` (implements both), `AiUnavailableException` |
| `dto` | API response/request records; `dto/ai` holds the OpenAI-compatible wire format (`/embeddings`, `/chat/completions`) |
| `mapper` | `DocumentMapper` (row → response) |

## Database

Flyway migrations in `src/main/resources/db/migration`:

| Version | File | Creates |
|---|---|---|
| V1 | `V1__create_documents.sql` | `documents`: file bytes, SHA-256 `content_hash` (unique), status, attempts, lease token/expiry, retry time, last error |
| V2 | `V2__create_document_chunks.sql` | `vector` extension; `document_chunks` (text, token count, page range, `vector(768)` embedding, unique per document + index, cascade delete) with an HNSW `vector_cosine_ops` index |

**Next migration: V3.** Never edit a migration that has already run.

## Rules specific to this codebase

- **SQL is written by hand with `JdbcClient`.** No JPA. Rows are Java records (`DocumentRow`). Never `SELECT *`, and never select `documents.content` except in the worker.
- **The database enforces the guarantees.**
  - Duplicate uploads: `INSERT … ON CONFLICT (content_hash) DO NOTHING RETURNING id`, then look up by hash.
  - Worker claims (Slice 2): `FOR UPDATE SKIP LOCKED`.
  - Writes are fenced by `lease_token`.
- **Times come from the database (`now()`)**, are stored as `TIMESTAMPTZ` and read as `Instant`. The JVM runs in UTC (the PostgreSQL 17 image rejects the legacy `Asia/Calcutta` zone name the driver would otherwise send).
- **Vectors** are passed to SQL as text literals (`CAST(:embedding AS vector)`, format `[0.1,0.2,…]`); no pgvector Java library. Distance is cosine (`<=>`).
- **AI calls** never run inside a database transaction and never retry inside the call. Every failure becomes `AiUnavailableException` with a short reason: network errors and timeouts, any non-2xx reply, unreadable bodies, the wrong vector count or size, and a chat reply whose `finish_reason` isn't `stop` (cut-off answers count as failures). Timeouts: connect 5 s, embedding read 60 s, chat read 120 s. Spring 7's JDK request factory reports a read timeout as `Request cancelled`.
- **Statuses** are stored uppercase (`READY`) and shown as the PRD's names (`Ready`) through `@JsonValue` on `DocumentStatus`.
- **Errors:** throw an `ApiException` subclass with the exact PRD message. Never build error bodies in controllers.

## Tests

- `*Test`: unit tests, run by Surefire (`./mvnw test`), no Docker.
- `*IT`: integration tests, run by Failsafe (`./mvnw verify`). They extend `IntegrationTest`:
  - real PostgreSQL + pgvector via Testcontainers;
  - `TRUNCATE documents CASCADE` before each test (also empties `document_chunks`);
  - worker scheduling off;
  - HTTP helpers (`upload`, `send`) that never throw on 4xx/5xx.
- AI client tests use WireMock and build the real client with `OpenAiCompatibleClient.create(...)` (`ai/OpenAiCompatibleClient*Test`).

## Key paths

| Path | What |
|---|---|
| `src/main/resources/application.yml` | All settings and defaults |
| `docker-compose.yml` | `postgres`, `ollama` (port not published, so a host Ollama on 11434 doesn't clash), `ollama-init` (pulls `nomic-embed-text` and the chat model, then exits), `app` |
| `src/test/java/com/docqa/TestcontainersConfiguration.java` | The pgvector test container |
| `src/test/java/com/docqa/IntegrationTest.java` | Base class for every `*IT` |
