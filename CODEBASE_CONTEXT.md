# Codebase context

Quick reference for working in this repository. `PRD.md` is the product contract, `SPEC.md` the engineering spec (decisions D1–D12, engineering calls A1–A14, task plan), and `CLAUDE.md` the coding and commit rules.

## Stack

Java 21, Spring Boot 4.2.1 (Web MVC, JDBC, Flyway, Validation), PostgreSQL 17 + pgvector 1.0, Maven Wrapper, JUnit 5 + Testcontainers + WireMock. AI through any OpenAI-compatible API (Ollama by default).

## Packages (`src/main/java/com/docqa`)

| Package | Contents |
|---|---|
| `com.docqa` | `DocqaApplication`: sets the JVM to UTC, then starts Spring |
| `config` | `DocQaProperties` (all `docqa.*` settings, validated at startup), `ApiKeyFilterConfig`, `AiClientConfig`, `WorkerConfig` (worker executor; scheduling only when `docqa.worker.enabled=true`) |
| `security` | `ApiKeyFilter`: checks `X-API-Key` on every request before anything else runs |
| `error` | `ApiException` (status + PRD message) and its subclasses (`UnsupportedFileTypeException` 415, `DocumentNotFoundException` 404, `DocumentNotReadyException` 409); `GlobalExceptionHandler` turns every error into `{"error": "..."}`, including `AiUnavailableException` → 503 and validation → 400 |
| `document` | Upload and status: `DocumentController`, `DocumentService`, `DocumentRepository`, `FileTypeDetector`, `ContentHasher`, row records and enums |
| `ai` | `EmbeddingClient`, `ChatClient`, `OpenAiCompatibleClient` (implements both), `AiUnavailableException` |
| `pipeline` | Background processing: `DocumentWorker` (scheduled poll), `DocumentProcessor` (one claimed document, start to finish), `LeaseRepository` (claim, sweep, fenced status writes), `ChunkRepository` (batch chunk insert), `Backoff`, `Claim`, `LeaseLostException`, `VectorLiteral` |
| `pipeline/parse` | `DocumentParser` (picks a parser, applies the permanent checks), `PdfParser` (PDFBox, one `PageText` per page), `TextParser` (strict UTF-8), `TextNormalizer`, `PermanentProcessingException` |
| `ask` | `POST /ask`: `AskController`, `AskService` (scope → embed → search → chat → parse → map), `ChunkSearchRepository` (pgvector cosine search), `PromptBuilder`, `AnswerParser`, `ChunkMatch`, `ParsedAnswer` |
| `pipeline/chunk` | `Chunker` (paragraph → sentence → word packing with whole-unit overlap), `TokenCounter` (JTokkit `cl100k_base`), `Chunk` |
| `dto` | API response/request records; `dto/ai` holds the OpenAI-compatible wire format (`/embeddings`, `/chat/completions`) |
| `mapper` | `DocumentMapper` (row → response), `CitationMapper` (`ChunkMatch` → `CitationResponse`, 300-character excerpt, similarity to 3 decimals) |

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
  - Worker claims: one `UPDATE … WHERE id = (SELECT … FOR UPDATE SKIP LOCKED)` that also sets `PARSING`, bumps `attempt_count` and writes a new `lease_token`.
  - Every worker write after the claim is fenced by `lease_token` (and the expected status where there is one). Zero rows updated means `LeaseLostException`: the worker drops the job and writes nothing more.
  - Chunks and `READY` are written in one transaction (`TransactionTemplate`): fenced `UPDATE` first, then `DELETE` + batch `INSERT` of chunks. No other code writes chunks.
- **Times come from the database (`now()`)**, are stored as `TIMESTAMPTZ` and read as `Instant`. The JVM runs in UTC (the PostgreSQL 17 image rejects the legacy `Asia/Calcutta` zone name the driver would otherwise send).
- **Vectors** are passed to SQL as text literals (`CAST(:embedding AS vector)`, format `[0.1,0.2,…]`); no pgvector Java library. Distance is cosine (`<=>`).
- **AI calls** never run inside a database transaction and never retry inside the call. Every failure becomes `AiUnavailableException` with a short reason: network errors and timeouts, any non-2xx reply, unreadable bodies, the wrong vector count or size, and a chat reply whose `finish_reason` isn't `stop` (cut-off answers count as failures). Timeouts: connect 5 s, embedding read 60 s, chat read 120 s. Spring 7's JDK request factory reports a read timeout as `Request cancelled`.
- **Pipeline failures:** `PermanentProcessingException` → `DEAD` at once; any other exception → `FAILED` with backoff (`30 s × 2^(n−1)`, cap 10 min), or `DEAD` on attempt 5; `LeaseLostException` → no write. `last_error` is the exception message cut to 1,000 characters.
- **Worker concurrency** is a semaphore of `docqa.worker.concurrency` permits in front of an executor with the same pool size. A permit is released when processing ends, however it ends.
- **Asking** writes nothing. Order: validate → resolve scope (unknown/malformed id → 404; none `Ready` → 409) → embed with the query prefix → search `Ready` chunks (top 5, similarity ≥ 0.60) → if none, not-found without calling the chat model → chat → `AnswerParser` (`NOT_FOUND` or no valid `[n]` → not-found) → citations in the order first cited. The search runs in a read-only transaction that first sets `hnsw.iterative_scan = relaxed_order`; the distance cutoff is applied outside the `ORDER BY … LIMIT` subquery so the HNSW index is used.
- **Tuned defaults:** chunks 120 tokens / 20 overlap, `min-similarity` 0.60 (measurements in `DECISIONS.md`). Changing them needs a re-run of the measurement on `samples/`, and of `./mvnw verify -Pollama`.
- **Statuses** are stored uppercase (`READY`) and shown as the PRD's names (`Ready`) through `@JsonValue` on `DocumentStatus`.
- **Errors:** throw an `ApiException` subclass with the exact PRD message. Never build error bodies in controllers.

## Tests

- `*Test`: unit tests, run by Surefire (`./mvnw test`), no Docker.
- `*IT`: integration tests, run by Failsafe (`./mvnw verify`). They extend `IntegrationTest`:
  - real PostgreSQL + pgvector via Testcontainers;
  - `TRUNCATE documents CASCADE` before each test (also empties `document_chunks`);
  - worker scheduling off;
  - HTTP helpers (`upload`, `send`) that never throw on 4xx/5xx.
- The real AI client is replaced in ITs by `FakeEmbeddingClient` (`@Primary`, from `FakeAiClients`): words hashed into 768 buckets, scriptable failures (`failNext`, `failAlways`, `failAlwaysWith`), recorded calls. Reset before each test.
- Pipeline ITs extend `pipeline/PipelineIntegrationTest` and drive work synchronously (`claimNext()` + `processor.process(...)`, or `worker.pollOnce()` + Awaitility). Retries are made due with SQL (`makeRetryDue`), leases expired with SQL (`expireLease`).
- `pipeline/parse/PdfFixtures` builds test PDFs with PDFBox (multi-page, blank pages, password-protected).
- `FakeChatClient` (also from `FakeAiClients`) answers with the first line of source `[1]` plus ` [1]`, or a scripted reply (`replyWith`), or fails (`failAlways`). `FakeAiClients` is skipped when `docqa.test.fake-ai=false`; the IT base then leaves `embeddings`/`chat` null.
- `ask/AskAiFailureIT` runs the real AI client against WireMock (own context, `docqa.test.fake-ai=false`, base URL from `@DynamicPropertySource`).
- `ask/OllamaSmokeIT` is tagged `ollama` and excluded by default; `./mvnw verify -Pollama` runs only it, against Ollama on `localhost:11434`.
- AI client tests use WireMock and build the real client with `OpenAiCompatibleClient.create(...)` (`ai/OpenAiCompatibleClient*Test`).

## Key paths

| Path | What |
|---|---|
| `src/main/resources/application.yml` | All settings and defaults |
| `docker-compose.yml` | `postgres`, `ollama` (port not published, so a host Ollama on 11434 doesn't clash), `ollama-init` (pulls `nomic-embed-text` and the chat model, then exits), `app` |
| `src/test/java/com/docqa/TestcontainersConfiguration.java` | The pgvector test container |
| `src/test/java/com/docqa/IntegrationTest.java` | Base class for every `*IT` |
| `src/main/java/com/docqa/pipeline/LeaseRepository.java` | Every lease SQL statement (claim, sweep, fenced writes) |
| `src/main/java/com/docqa/pipeline/DocumentProcessor.java` | The pipeline stages and the failure rules |
| `src/main/java/com/docqa/ask/AskService.java` | The ask flow and scope rules |
| `src/main/java/com/docqa/ask/PromptBuilder.java` | The system prompt (grounding rules) and source formatting |
| `samples/` | `handbook.md` and the 3-page `travel-policy.pdf` used for tuning, the README walkthrough and the smoke test |
| `DECISIONS.md` | Trade-offs and the tuning measurements |
