# DocQA

Upload documents, ask questions about them, and get answers that come only from those documents, with a citation for every claim. If the documents don't hold the answer, DocQA says *"I couldn't find this in your documents."* instead of guessing.

Behind that is a processing pipeline built to survive crashes, retries and failing AI services without losing work or doing it twice. Phase 1 is a local API with no frontend.

## Quick start

Needs Docker. Three commands:

```bash
git clone https://github.com/Ansh2099/DocQA.git
cd DocQA
docker compose up -d --build
```

This starts PostgreSQL (with pgvector), Ollama, and the app on `http://localhost:8080` with the API key `local-dev-key`. On the first start Ollama downloads `nomic-embed-text` (274 MB) and `llama3.2:3b` (2 GB). To wait until both are in:

```bash
docker compose wait ollama-init
```

Documents uploaded before the models arrive aren't lost: they go `Failed` with "model not found" and retry on their own until it works.

### Try it

Upload the sample handbook and the 3-page sample PDF:

```bash
curl -i -H "X-API-Key: local-dev-key" -F "file=@samples/handbook.md" localhost:8080/documents
curl -H "X-API-Key: local-dev-key" -F "file=@samples/travel-policy.pdf" localhost:8080/documents
```

```
HTTP/1.1 202
Location: /documents/db778431-cff7-43d7-9b7c-a84a2ac632d3
{"id":"db778431-…","filename":"handbook.md","fileType":"MARKDOWN","status":"Uploaded","attemptCount":0,"lastError":null,"nextRetryAt":null,"chunkCount":0,…}
```

A worker picks each file up within a couple of seconds. Check one (use the `id` from the reply):

```bash
curl -H "X-API-Key: local-dev-key" localhost:8080/documents/<id>
```

```
{"id":"db778431-…","filename":"handbook.md","status":"Ready","attemptCount":1,"lastError":null,"nextRetryAt":null,"chunkCount":6,…}
```

Ask a question:

```bash
curl -H "X-API-Key: local-dev-key" -H "Content-Type: application/json" \
     -d '{"question": "How many vacation days do full-time employees get?"}' localhost:8080/ask
```

```json
{
  "answer": "Full-time employees receive 20 days of paid vacation per calendar year. [1]",
  "citations": [
    {
      "source": 1,
      "documentId": "db778431-…",
      "filename": "handbook.md",
      "chunkIndex": 0,
      "pageStart": null,
      "pageEnd": null,
      "similarity": 0.842,
      "excerpt": "# Fernhill Analytics Employee Handbook\n\nThis handbook explains…"
    }
  ],
  "notReadyDocumentIds": []
}
```

A question about the PDF cites its page (`"What is the hotel limit per night in Paris?"` → `220 euros`, `travel-policy.pdf`, `pageStart: 2`). A question the documents don't cover:

```bash
curl -H "X-API-Key: local-dev-key" -H "Content-Type: application/json" \
     -d '{"question": "What is the capital of France?"}' localhost:8080/ask
```

```json
{"answer":"I couldn't find this in your documents.","citations":[],"notReadyDocumentIds":[]}
```

To search only some documents, add `"documentIds": ["<id>", …]`. Named documents that aren't `Ready` yet are skipped and listed in `notReadyDocumentIds`.

The first answer after a start is slow (about 30 s on a laptop CPU, while Ollama loads the chat model); later ones take a few seconds.

```bash
docker compose logs -f app    # follow the app's logs
docker compose down           # stop (documents and models are kept in volumes)
docker compose down -v        # stop and delete documents and downloaded models
```

## Status

Phase 1 is complete (see [`SPEC.md`](SPEC.md) for the plan):

| Slice | Scope | State |
|---|---|---|
| 1. Upload | Project setup, Docker Compose, `documents` schema, API key, duplicate-safe upload, document status | **Done** |
| 2. Pipeline | Background workers with leases, retries and `Dead` handling; PDF/Markdown/text parsing, chunking, embeddings | **Done** |
| 3. Asking | Similarity search, grounded answers with citations, AI failure handling, tuning on sample documents, `DECISIONS.md` | **Done** |

## How it works

- **Upload:** the file's SHA-256 hash is unique in the database, so the same content uploaded twice, even at the same moment, creates one document. The reply comes back straight away with status `Uploaded`.
- **Processing:** workers claim documents with `SELECT … FOR UPDATE SKIP LOCKED` and hold a 5-minute lease that they renew while working. The file is parsed (PDFBox for PDFs, page by page), split into ~120-token chunks on paragraph and sentence boundaries, embedded, and stored with its chunks in one transaction.
  - **Crashes:** a crashed worker's document is picked up again once its lease runs out. Every write is fenced by a per-claim lease token, so a stalled worker that wakes up late can't overwrite anything.
  - **Retries:** temporary failures are retried after 30 s, 1 min, 2 min and 4 min. After 5 attempts the document is `Dead`, with its last error.
  - **Unfixable files:** empty files, scanned PDFs with no text, corrupt or password-protected PDFs and non-UTF-8 text go straight to `Dead` with a clear reason.
- **Asking:** the question is embedded and compared with the stored chunks of `Ready` documents by cosine similarity (pgvector, HNSW index). Only the top 5 chunks above a similarity cutoff (0.60) reach the model, which must cite them as `[1]`, `[2]`. If nothing passes the cutoff, the model isn't called. An answer without valid citations, or the model's `NOT_FOUND`, becomes *"I couldn't find this in your documents."*
- **AI failures:** a slow or failing AI service gives `503 AI service unavailable, try again.` It never gives half an answer, and never marks a document `Ready` by mistake.

The reasoning behind each choice is in [`DECISIONS.md`](DECISIONS.md).

## Tech stack

- Java 21, Spring Boot 4.2.1 (Web MVC, JDBC via `JdbcClient`, Flyway, Validation)
- PostgreSQL 17 with pgvector 1.0 (`pgvector/pgvector:1.0.0-pg17`)
- Ollama through its OpenAI-compatible API: `nomic-embed-text` (768-dimension embeddings) and `llama3.2:3b` for answers
- Apache PDFBox and JTokkit for parsing and chunking
- JUnit 5, Testcontainers, WireMock, Awaitility

## Prerequisites

- Docker (Docker Desktop on Windows/macOS): enough for the quick start
- JDK 21: only to run from source or run the tests

Maven is not needed. Use the included wrapper (`./mvnw`, or `mvnw.cmd` on Windows).

## Other ways to run

### Using the Ollama on your machine

If Ollama is already installed on the host (faster where Docker can't use the GPU), skip the Ollama containers:

```bash
ollama pull nomic-embed-text && ollama pull llama3.2:3b
DOCQA_AI_BASE_URL=http://host.docker.internal:11434/v1 docker compose up -d --build postgres app
```

Or put `DOCQA_AI_BASE_URL` in `.env` (see `.env.example`). Set `OLLAMA_CONTEXT_LENGTH=8192` for the host Ollama, so long prompts are never cut.

### From source

Start only the database in Docker, and run the app with Maven (it uses Ollama on `localhost:11434`):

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
./mvnw verify -Pollama   # only the smoke test against a real Ollama on localhost:11434
```

- Integration tests always run against real PostgreSQL with pgvector, never an in-memory database.
- The AI is replaced by deterministic fakes in integration tests, except `AskAiFailureIT`, which runs the real client against WireMock to prove timeouts, resets, server errors and cut-off answers all become `503`.
- `OllamaSmokeIT` (tag `ollama`, left out of the default build) uploads both samples and checks real answers, citations and not-found replies.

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

Other settings are under `docqa.*` in [`application.yml`](src/main/resources/application.yml):

| Setting | Default | Purpose |
|---|---|---|
| `docqa.worker.concurrency` | `2` | Documents processed at once per app instance |
| `docqa.worker.lease-duration` | `5m` | How long a silent worker keeps a document |
| `docqa.worker.max-attempts` | `5` | Attempts before `Dead` |
| `docqa.worker.backoff-base` / `backoff-cap` | `30s` / `10m` | Retry wait: doubles each time, up to the cap |
| `docqa.chunking.max-tokens` / `overlap-tokens` | `120` / `20` | Chunk size and overlap (tuned on `samples/`) |
| `docqa.retrieval.top-k` | `5` | Chunks given to the model |
| `docqa.retrieval.min-similarity` | `0.60` | Cosine similarity a chunk needs to count as relevant |
| `docqa.ai.chat.read-timeout` | `120s` | Longest wait for an answer |

## API

Every request needs the `X-API-Key` header.

| Method | Path | Auth | Purpose | State |
|---|---|---|---|---|
| POST | `/documents` | `X-API-Key` | Upload a PDF, Markdown or text file (multipart part `file`, up to 10 MB). `202` + `Location` for a new document, `200` with the existing one for a duplicate | Works |
| GET | `/documents/{id}` | `X-API-Key` | Status, attempt count, last error, chunk count | Works |
| POST | `/ask` | `X-API-Key` | `{"question": "...", "documentIds": [...]}` (ids optional, up to 50) returns an answer and its citations (document, chunk, page) | Works |

Uploading the same content again, under any name, returns `200` with the same `id`.

Errors:

```bash
curl localhost:8080/documents/<id>                                              # {"error":"Missing or wrong API key."}       401
curl -H "X-API-Key: local-dev-key" -F "file=@letter.docx" localhost:8080/documents   # {"error":"Unsupported file type."}         415
curl -H "X-API-Key: local-dev-key" -F "file=@big.txt" localhost:8080/documents       # {"error":"File too large."}  (over 10 MB)  413
```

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
| `File is required.` | 400 (no `file` part in the upload) |
| `Question is required.` / `Question is too long.` | 400 (blank, or over 2,000 characters) |
| `Too many documents.` | 400 (over 50 `documentIds`) |
| `Invalid request body.` | 400 (missing or malformed JSON) |

When nothing relevant is found, `/ask` returns `200` with the answer `I couldn't find this in your documents.` and no citations. Unknown or malformed ids in `documentIds` give `404`; named documents that are all still processing (or `Dead`) give `409`, as does a question when no document is `Ready` yet.

## Notes

- **The JVM runs in UTC.** Some Windows setups report the time zone as `Asia/Calcutta`, a legacy name the PostgreSQL 17 image rejects when the driver connects. The app's `main` and the test configuration both set UTC.
- **Port 5432:** Compose publishes PostgreSQL on `5432`. If a local PostgreSQL server already uses that port, stop it or change the published port in `docker-compose.yml`.

## Project documents

- [`PRD.md`](PRD.md): what DocQA must do, and its acceptance criteria
- [`SPEC.md`](SPEC.md): how it's built: data model, worker leases, retries, retrieval, API contract and the task plan
- [`CLAUDE.md`](CLAUDE.md): coding and commit conventions for this repository
- [`DECISIONS.md`](DECISIONS.md): design trade-offs in plain language, with the tuning measurements
- [`CODEBASE_CONTEXT.md`](CODEBASE_CONTEXT.md): architecture, packages and rules, for working in the code
