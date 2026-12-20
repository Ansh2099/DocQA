# DocQA

Upload documents, ask questions about them, and get answers that come only from those documents, with a citation for every claim. If the documents don't hold the answer, DocQA says *"I couldn't find this in your documents."* instead of guessing.

Behind that is a processing pipeline built to survive crashes, retries and failing AI services without losing work or doing it twice. Phase 1 is a local API with no frontend.

## Status

Phase 1 is being built in three slices (see [`SPEC.md`](SPEC.md)).

| Slice | Scope | State |
|---|---|---|
| 1. Upload | Project setup, Docker Compose, `documents` schema, API key, duplicate-safe upload, document status | In progress: setup, schema, repository and response mapping done; upload service, API key filter and endpoints next |
| 2. Pipeline | Background workers with leases, retries and `Dead` handling; PDF/Markdown/text parsing, chunking, embeddings | Not started |
| 3. Asking | Similarity search, grounded answers with citations, AI failure handling, `DECISIONS.md` | Not started |

The API below is the planned contract. Nothing is served yet: every path returns `404`.

## How it works

- **Upload:** the file's SHA-256 hash is unique in the database, so the same content uploaded twice, even at the same moment, creates one document. The reply comes back straight away with status `Uploaded`.
- **Processing:** workers claim documents with `SELECT … FOR UPDATE SKIP LOCKED` and hold a 5-minute lease that they renew while working.
  - **Crashes:** a crashed worker's document is picked up again once its lease runs out.
  - **Retries:** temporary failures are retried with a doubling wait. After 5 attempts the document is `Dead`, with its last error.
  - **Unfixable files:** empty or unreadable files go straight to `Dead`.
- **Asking:** the question is embedded and compared with stored chunks by cosine similarity (pgvector, HNSW index). Only chunks above a similarity cutoff are given to the model, which must cite them. An answer without valid citations is replaced by the not-found message.
- **AI failures:** a slow or failing AI service gives `503 AI service unavailable, try again.` It never gives half an answer, and never marks a document `Ready` by mistake.

## Tech stack

- Java 21, Spring Boot 4.2.1 (Web MVC, JDBC via `JdbcClient`, Flyway, Validation)
- PostgreSQL 17 with pgvector 1.0 (`pgvector/pgvector:1.0.0-pg17`)
- Ollama through its OpenAI-compatible API: `nomic-embed-text` (768-dimension embeddings) and `llama3.2:3b` for answers *(Slice 2 and 3)*
- Apache PDFBox and JTokkit for parsing and chunking *(Slice 2)*
- JUnit 5, Testcontainers, Awaitility

## Prerequisites

- JDK 21
- Docker (Docker Desktop on Windows/macOS)

Maven is not needed. Use the included wrapper (`./mvnw`, or `mvnw.cmd` on Windows).

## Running

### With Docker Compose

```bash
docker compose up -d --build
```

This starts PostgreSQL and the app on `http://localhost:8080`, using the API key `local-dev-key`. To change the key, copy `.env.example` to `.env` and edit it.

```bash
docker compose logs -f app    # follow the app's logs
docker compose down           # stop (data is kept in the pgdata volume)
docker compose down -v        # stop and delete the data
```

### From source

Start only the database in Docker, and run the app with Maven:

```bash
docker compose up -d postgres
DOCQA_API_KEY=local-dev-key ./mvnw spring-boot:run
```

On PowerShell:

```powershell
docker compose up -d postgres
$env:DOCQA_API_KEY = "local-dev-key"; ./mvnw spring-boot:run
```

Or let Testcontainers start a throwaway database for you, with no Compose:

```bash
./mvnw spring-boot:test-run -Dspring-boot.run.arguments=--docqa.api-key=local-dev-key
```

The app refuses to start without an API key:

```
Binding to target com.docqa.config.DocQaProperties failed:
    Property: docqa.apiKey
    Reason: must not be blank
```

## Tests

```bash
./mvnw test      # unit tests, no Docker needed
./mvnw verify    # unit tests plus *IT integration tests against PostgreSQL + pgvector in Testcontainers
```

Integration tests always run against real PostgreSQL with pgvector, never an in-memory database.

## Configuration

| Environment variable | Default | Purpose |
|---|---|---|
| `DOCQA_API_KEY` | *(none, required)* | The key every request must send in `X-API-Key` |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/docqa` | Database |
| `SPRING_DATASOURCE_USERNAME` / `_PASSWORD` | `docqa` / `docqa` | Database credentials |
| `DOCQA_AI_BASE_URL` | `http://localhost:11434/v1` | Any OpenAI-compatible API (Ollama by default) |
| `DOCQA_AI_API_KEY` | *(empty)* | Sent as a bearer token when set |
| `DOCQA_EMBEDDING_MODEL` | `nomic-embed-text` | Must return 768-dimension vectors |
| `DOCQA_CHAT_MODEL` | `llama3.2:3b` | Model that writes the answers |

Worker, chunking, retrieval and timeout settings are under `docqa.*` in [`application.yml`](src/main/resources/application.yml).

## API (planned)

Every request needs the `X-API-Key` header.

| Method | Path | Auth | Purpose |
|---|---|---|---|
| POST | `/documents` | `X-API-Key` | Upload a PDF, Markdown or text file (multipart part `file`, up to 10 MB). `202` for a new document, `200` with the existing one for a duplicate |
| GET | `/documents/{id}` | `X-API-Key` | Status, attempt count, last error and chunk count |
| POST | `/ask` | `X-API-Key` | `{"question": "...", "documentIds": [...]}` returns an answer and its citations (document, chunk, page) |

Statuses: `Uploaded`, `Parsing`, `Chunking`, `Embedding`, `Ready`, `Failed` (will retry), `Dead` (gave up).

Errors come back as `{"error": "<message>"}`:

| Message | Status |
|---|---|
| `Unsupported file type.` | 415 |
| `File too large.` | 413 |
| `Document not found.` | 404 |
| `Document not ready yet.` | 409 |
| `AI service unavailable, try again.` | 503 |
| `Missing or wrong API key.` | 401 |

When nothing relevant is found, `/ask` returns `200` with the answer `I couldn't find this in your documents.` and no citations.

## Notes

- **The JVM runs in UTC.** Some Windows setups report the time zone as `Asia/Calcutta`, a legacy name the PostgreSQL 17 image rejects when the driver connects. The app's `main` and the test configuration both set UTC.
- **Port 5432:** Compose publishes PostgreSQL on `5432`. If a local PostgreSQL server already uses that port, stop it or change the published port in `docker-compose.yml`.

## Project documents

- [`PRD.md`](PRD.md): what DocQA must do, and its acceptance criteria
- [`SPEC.md`](SPEC.md): how it's built: data model, worker leases, retries, retrieval, API contract and the task plan
- [`CLAUDE.md`](CLAUDE.md): coding and commit conventions for this repository
- `DECISIONS.md`: design trade-offs in plain language *(Slice 3)*
