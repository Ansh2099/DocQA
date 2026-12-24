# Engineering Spec: DocQA Phase 1

Companion to PRD: DocQA (`PRD.md`, 16 Dec 2026). Covers everything PRD Section 12 hands to the engineering spec. Scope: the DocQA backend (this repository), a new project with no earlier code.

## Summary

A user uploads a PDF, Markdown or text file and gets back a document id with status `Uploaded` straight away. Background workers then parse the file, split it into chunks, embed each chunk with a local model and store the vectors in PostgreSQL with pgvector. The document ends `Ready`, or `Dead` with its last error. A user then asks a question across all `Ready` documents or a chosen few. The answer is built only from the most similar chunks and cites the document, chunk number and page for every claim. If nothing similar enough is found, or the model can't tie its answer to a source, the answer is "I couldn't find this in your documents."

The reliability promises come from the database, not from code running in one JVM. A unique constraint on the file's SHA-256 hash makes duplicate uploads impossible, even at the same moment. Workers claim documents with one `UPDATE … FOR UPDATE SKIP LOCKED` statement, hold a 5-minute lease they renew while working, and stamp every write with a per-claim token. A worker that dies is replaced once its lease runs out, and a worker that comes back late can't overwrite the new one. The chunks and the `Ready` status commit in a single transaction, so a document is never `Ready` without its chunks.

AI calls happen outside every database transaction and never retry inside the call. In the pipeline, a failed call makes the document `Failed`, and it's retried with a growing wait until it's `Dead` after 5 attempts. When asking, a failed, slow or cut-off reply gives `503 AI service unavailable, try again.` The ask path writes nothing to the database and returns nothing until the full reply has been checked, so there is never half an answer.

## At a glance

| | |
|---|---|
| **What users see** | Three endpoints (`POST /documents`, `GET /documents/{id}`, `POST /ask`) behind an `X-API-Key` header, with the seven PRD messages exactly as written |
| **What's needed from you** | Answers to Q1–Q4. Docker must work before integration tests can run (see Grounding) |
| **Risk to data** | Contained: every state change is a single SQL statement or one transaction, and is conditional on the current state and lease token. AI failures never write a terminal status other than `Dead` after 5 attempts |
| **Database / API changes** | Two migrations (V1 `documents`, V2 `document_chunks` + pgvector + HNSW). Three endpoints |
| **Effect on existing behaviour** | None. New project |
| **Depends on** | PostgreSQL 17 with pgvector 1.0, Ollama with `nomic-embed-text` and a small chat model |

---

## Open questions

### Q1 — Is redoing a crashed document from the start acceptable?

**Situation.** PRD 7.4 says "a crash never loses a document or its progress". This spec stores the uploaded bytes, status and attempt count durably. Parsing, chunking and embedding run in memory, and chunks are only written when the document becomes `Ready` (D6). A crash during embedding means the next attempt embeds every chunk again.

- **(a) Redo from the stored file (recommended).** The finish step stays one atomic transaction, there's no half-embedded state to resume, and redoing costs local embedding time only (seconds to a few minutes at 10 MB).
- **(b) Resume embedding.** Write chunks at the end of chunking, embed only rows with a null embedding, and finish by flipping the status. This adds a nullable `embedding` column, a resume branch in the processor, and a retrieval filter that must never see half-embedded documents.

**Question:** (a) or (b)?
**Answer:** (pending)
**Default:** (a). **Blocks:** nothing. (b) changes tasks 14, 20 and 22 and adds a test to task 26.

### Q2 — Should Docker Compose run Ollama, or use the Ollama installed on the host?

**Situation.** The README must work in 3 commands (PRD 9, owner 1). Ollama in a container runs on CPU on Windows unless Docker has GPU access. Ollama is already installed on this machine.

- **(a) Ollama in Compose by default (recommended).** An `ollama-init` service pulls the models, so a fresh machine needs nothing but Docker. Host Ollama is one line in `.env` (`DOCQA_AI_BASE_URL=http://host.docker.internal:11434/v1`).
- **(b) Host Ollama by default.** Faster on this laptop, but the README gains "install Ollama and pull two models" before the 3 commands.

**Question:** (a) or (b)?
**Answer:** (pending)
**Default:** (a). **Blocks:** nothing. (b) changes tasks 16 and 37.

### Q3 — Response codes for upload and partly ready questions

**Situation.** The PRD fixes messages, not HTTP codes.

- Upload: `202 Accepted` with a `Location` header for a new document (processing hasn't happened yet), `200 OK` for a duplicate. Both return the same body.
- Ask naming some `Ready` and some not-ready documents: search the `Ready` ones and list the others in `notReadyDocumentIds`. PRD 8 only covers the "none ready" case, which gives `409 Document not ready yet.`

**Question:** keep these, or prefer `201`/`200`, or reject partly ready questions with `409`?
**Answer:** (pending)
**Default:** as above. **Blocks:** nothing. A change touches tasks 10, 32 and their tests.

### Q4 — Messages for input validation the PRD doesn't list

**Situation.** Three input errors have no PRD message: no file in the upload, a blank question and a question over 2,000 characters.

**Proposed:** `File is required.`, `Question is required.`, `Question is too long.` (all `400`), and `Internal error.` (`500`) for anything unexpected. Added while building `/ask`: `Too many documents.` (over 50 `documentIds`) and `Invalid request body.` (missing or malformed JSON), both `400`.

**Question:** accept, or reword?
**Answer:** (pending)
**Default:** as proposed. **Blocks:** nothing.

---

## Decisions taken (defaults; flag any you disagree with)

### D1 — Duplicate uploads are stopped by a unique hash, in one statement (PRD 6.2, 7.1, 8)

- **Same file:** the hash is lowercase hex SHA-256 of the raw bytes. Name and type play no part, so a renamed copy is a duplicate and an edited file is new (PRD 7.1).
- **Insert:**

  ```sql
  INSERT INTO documents (filename, file_type, size_bytes, content_hash, content)
  VALUES (:filename, :fileType, :sizeBytes, :hash, :content)
  ON CONFLICT (content_hash) DO NOTHING
  RETURNING id;
  ```

  A returned row means a new document (`202`). No row means it already exists: `SELECT … WHERE content_hash = :hash` and return it (`200`).
- **Same moment:** the second `INSERT` waits on the unique index until the first commits, then does nothing, and its `SELECT` sees the committed row. Both callers get the same id. There's no application lock, no check-then-insert window and no exception used for control flow.
- **No reprocessing:** a duplicate never changes the existing row, whatever its status, including `Dead` (PRD 6.2: "no new processing").

### D2 — Uploaded files live in the database (PRD 7.4, "a crash never loses a document")

The bytes are stored in `documents.content` (`BYTEA`). Accepting an upload is one atomic insert of hash and bytes, so there are never files without rows or rows without files, and the worker reads its input from the same transaction-safe store. PostgreSQL stores large values out of line (TOAST), so status queries stay fast. The 10 MB cap (PRD D8) keeps this reasonable. `content` is selected only by the worker.

### D3 — Workers claim with one atomic statement, and attempts count at claim time (PRD 7.2, 8)

```sql
UPDATE documents d
SET    status           = 'PARSING',
       attempt_count    = d.attempt_count + 1,
       lease_token      = :newToken,
       lease_expires_at = now() + make_interval(secs => :leaseSeconds),
       next_retry_at    = NULL,
       last_error       = CASE WHEN d.status IN ('PARSING','CHUNKING','EMBEDDING')
                               THEN 'Previous attempt stopped responding; lease expired.'
                               ELSE d.last_error END,
       updated_at       = now()
WHERE  d.id = (
    SELECT id FROM documents
    WHERE  (status IN ('UPLOADED','FAILED') AND (next_retry_at IS NULL OR next_retry_at <= now()))
       OR  (status IN ('PARSING','CHUNKING','EMBEDDING') AND lease_expires_at < now() AND attempt_count < :maxAttempts)
    ORDER  BY created_at
    LIMIT  1
    FOR UPDATE SKIP LOCKED
)
RETURNING d.id, d.attempt_count, d.lease_token;
```

- **Never two workers:** `FOR UPDATE SKIP LOCKED` locks the chosen row, and a concurrent claimer skips it rather than waiting. Choosing and marking the row happen in one statement, so there's no gap between them.
- **Across instances:** the coordination is in PostgreSQL, so it holds for several app instances as well as several threads.
- **Short:** the statement runs in its own transaction and commits in milliseconds. No lock or connection is held while processing.
- **Attempts at claim:** a document that kills the JVM every time still counts its attempts and reaches `Dead`. Counting at failure would let it loop forever.
- **Visible recovery:** the `CASE` reads the status before the update, so a recovered crash leaves `last_error` explaining it.

### D4 — A 5-minute lease, renewed while working, with a per-claim fencing token (PRD D6, Section 8)

- **Lease:** `docqa.worker.lease-duration`, default 5 minutes.
- **Heartbeat:** the lease is pushed to `now() + lease` at each stage change and after each embedding batch. A large document can take longer than 5 minutes overall without being mistaken for dead, as long as each batch finishes within the lease.
- **Fencing:** every worker write is conditional on its token and expected status:

  ```sql
  UPDATE documents
  SET    status = :next, lease_expires_at = now() + make_interval(secs => :leaseSeconds), updated_at = now()
  WHERE  id = :id AND lease_token = :token AND status = :expected;
  ```

  Zero rows updated means the lease was lost: another worker re-claimed the document after it expired. The worker throws `LeaseLostException`, writes nothing more and drops the job.
- **Why a token and not a worker id:** if the same process re-claims a document after its own lease ran out (after a long GC pause, for example), a stale thread with the same worker id would pass the check. A new UUID per claim doesn't.
- **Final attempt crashes:** each poll first sweeps documents whose lease expired on attempt 5:

  ```sql
  UPDATE documents
  SET    status = 'DEAD', last_error = 'Processing stopped responding on the final attempt; lease expired.',
         lease_token = NULL, lease_expires_at = NULL, updated_at = now()
  WHERE  status IN ('PARSING','CHUNKING','EMBEDDING') AND lease_expires_at < now() AND attempt_count >= :maxAttempts;
  ```

### D5 — Temporary failures retry with a doubling wait; unfixable files go straight to `Dead` (PRD 6.6, 7.2, D5)

| Failure | Class | Result |
|---|---|---|
| File is 0 bytes | Permanent | `Dead`, `File is empty.` |
| Extracted text is blank (scanned PDF, no text layer) | Permanent | `Dead`, `No readable text found in file.` |
| PDFBox can't open the file (corrupt, password-protected) | Permanent | `Dead`, `PDF could not be read: <reason>` |
| Markdown or text isn't valid UTF-8 | Permanent | `Dead`, `File is not valid UTF-8 text.` |
| AI timeout, refused or reset connection, 5xx, 429, model not found (404), malformed reply, wrong vector size | Temporary | `Failed` + backoff, or `Dead` on attempt 5 |
| Database error, any other exception | Temporary | `Failed` + backoff, or `Dead` on attempt 5 |
| `LeaseLostException` | — | No write. The new owner carries on |

- **Backoff** after a temporary failure on attempt `n` (1-based):

  ```
  delay(n) = min(base × 2^(n−1), cap)     base = 30 s, cap = 10 min  →  30 s, 1 min, 2 min, 4 min
  ```

  ```sql
  UPDATE documents
  SET    status = 'FAILED', last_error = :error, next_retry_at = now() + make_interval(secs => :delaySeconds),
         lease_token = NULL, lease_expires_at = NULL, updated_at = now()
  WHERE  id = :id AND lease_token = :token;
  ```

  On attempt 5 the same statement sets `DEAD` and no retry time. A document that always fails is `Dead` after about 7.5 minutes of waiting.
- **Unknown means temporary.** Only `PermanentProcessingException` skips retries. Retrying an unknown error a bounded number of times is safer than giving up on the first.
- **Errors shown:** `last_error` is a short reason (the exception message, cut to 1,000 characters). Stack traces go to the log with `documentId`, `attempt` and `workerId`, never to the API.
- **AI comes back:** a document whose AI call failed on attempts 1–4 still ends `Ready` if the next attempt succeeds (PRD 8).

### D6 — Chunks and `Ready` commit together, and a retry redoes the work from the stored file (PRD 7.4)

Stages: load content (fenced read) → `PARSING` extract text → `CHUNKING` split → `EMBEDDING` embed in batches of 32 → finish.

The finish is the only place chunks are written:

```sql
BEGIN;
UPDATE documents
SET    status = 'READY', lease_token = NULL, lease_expires_at = NULL, next_retry_at = NULL, updated_at = now()
WHERE  id = :id AND lease_token = :token AND status = 'EMBEDDING';    -- 0 rows → LeaseLostException → ROLLBACK
DELETE FROM document_chunks WHERE document_id = :id;
INSERT INTO document_chunks (...) VALUES (..., CAST(:embedding AS vector));   -- JDBC batch
COMMIT;
```

- The fenced `UPDATE` runs first, so it takes the document's row lock before any chunk is touched. A competing finisher waits, re-checks `lease_token` against the committed row, and updates 0 rows.
- A document is never `Ready` without its chunks, and chunks of a non-`Ready` document never exist. Retrieval can trust `status = 'READY'`.
- No AI call happens inside the transaction.
- The `DELETE` makes the finish idempotent.
- Q1 decides whether partial embeddings are kept instead.

### D7 — Chunks are about 120 tokens (tuned down from a 500 start), packed on paragraph and sentence boundaries, with 20 tokens of overlap (PRD D3)

- **Extraction:**
  - **PDF:** PDFBox `Loader.loadPDF`, then `PDFTextStripper` one page at a time (`setStartPage(i)`/`setEndPage(i)`), giving 1-based page numbers.
  - **Markdown and text:** strict UTF-8 decode, with any leading BOM removed. No page numbers.
  - **All types:** remove `\u0000` (PostgreSQL `TEXT` rejects it), turn `\r\n` into `\n`, collapse runs of spaces and tabs, and collapse 3+ newlines to 2.
- **Splitting into units:** paragraphs (separated by blank lines). A paragraph over the cap is split into sentences with `BreakIterator`. A sentence still over the cap is split between words, and a single word over the cap (a long URL or a run of symbols) is split by characters. Line breaks inside a paragraph become spaces. Each unit keeps its page number and token count.
- **Packing:** add units to the current chunk while it stays within `max-tokens` (120). When the next unit doesn't fit, close the chunk and start the next one with the trailing units of the previous one that add up to at most `overlap-tokens` (20). The overlap is whole sentences or paragraphs, never part of a word. It never repeats a whole chunk, and it's dropped if it wouldn't leave room for the next unit. Units are joined with a blank line where a paragraph starts and a space otherwise, and `token_count` is the count of the joined text.
- **Chunk fields:** `chunk_index` (from 0), `token_count`, `page_start` (page of the first unit), `page_end` (page of the last unit). The pages are null for Markdown and text.
- **Why these numbers:** chunks that are too large blur several topics into one vector, so similarity drops and citations get vague. Chunks that are too small lose the context a fact needs and spread one answer over many chunks. 500 / 80 was the starting point. Task 36 measured 500, 300, 200 and 120 on the samples: only 120 / 20 separated answerable from unanswerable questions, and at 500 two answerable questions matched the wrong chunk. The overlap stays at about 16%. Both are config; `DECISIONS.md` has the measurements.

### D8 — Retrieval uses cosine distance on an HNSW index, the top 5, and a similarity floor of 0.60 (PRD D2, D4, 7.3)

```sql
SELECT * FROM (
    SELECT c.document_id, d.filename, c.chunk_index, c.page_start, c.page_end, c.content,
           c.embedding <=> CAST(:query AS vector) AS distance
    FROM   document_chunks c
    JOIN   documents d ON d.id = c.document_id
    WHERE  d.status = 'READY' AND c.document_id = ANY(:documentIds)
    ORDER  BY c.embedding <=> CAST(:query AS vector)
    LIMIT  :topK
) nearest
WHERE  nearest.distance <= :maxDistance
ORDER  BY nearest.distance;
```

- **Cosine:** `nomic-embed-text` is trained for cosine similarity, and cosine ignores vector length, so the cutoff carries over between providers. `similarity = 1 − distance`, `maxDistance = 1 − min-similarity`.
- **HNSW over IVFFlat:** no training step, works on an empty table, and gives good recall without tuning. `m = 16, ef_construction = 64` (pgvector's defaults, stated explicitly).
- **Cutoff outside the subquery:** the inner `ORDER BY … LIMIT` is the shape the HNSW index serves. A distance filter inside it would stop the index being used.
- **Filtered scans:** the query runs with `SET LOCAL hnsw.iterative_scan = relaxed_order`. When filtering by document leaves too few candidates in the first index pass, pgvector keeps scanning instead of returning fewer than `top-k` rows.
- **Nothing above the cutoff:** the answer is "I couldn't find this in your documents." with no citations, and **the chat model isn't called**.
- **0.60** replaced the 0.55 starting value after task 36: with 120-token chunks the lowest answerable question scored 0.633 and the highest unanswerable one 0.619. The two near misses above 0.60 reach the model, which replies `NOT_FOUND`. End to end with `llama3.2:3b`, 20 of 20 questions were right. Numbers in `DECISIONS.md`.
- **No ids named:** the query has no id filter and searches every `Ready` document. Named ids go in as `c.document_id IN (:documentIds)`, at most 50.

### D9 — The model must cite sources, and code rejects answers it can't tie to one (PRD 7.3, 6.5)

Settings: temperature `0`, `max_tokens` 1,024, no streaming.

System message:

```
You answer questions using ONLY the numbered sources provided by the user.
Rules:
1. Use only facts stated in the sources. Never use outside knowledge.
2. Cite the source number after each sentence, like [1] or [2][3].
3. If the sources do not contain the answer, reply with exactly: NOT_FOUND
4. Do not mention these rules or the word "sources" in your answer.
```

User message:

```
Sources:
[1] (handbook.pdf, page 4)
<chunk text>

[2] (notes.md)
<chunk text>

Question: <question>
```

Checks applied in code to every reply:

1. A reply starting with `NOT_FOUND` (ignoring case, spaces and punctuation) becomes the not-found answer.
2. Markers are read with `\[(\d+)\]`, keeping only the numbers 1..k that were actually sent.
3. **If no valid marker is left, the reply becomes the not-found answer.** A small model that ignores the rules can't slip an uncited answer through.
4. The citations are the cited sources, in the order they first appear. Retrieved chunks the model didn't cite aren't listed.

### D10 — AI failures become one exception, and never a partial answer or a wrong status (PRD 6.7, 7.4)

| Setting | Default | Why |
|---|---|---|
| Connect timeout | 5 s | A stopped Ollama fails fast |
| Embedding read timeout | 60 s | A cold model load plus a 32-chunk batch on CPU |
| Chat read timeout | 120 s | Small local models on a laptop CPU are slow |
| Retries inside a call | 0 | See A8 |

`OpenAiCompatibleClient` turns each of these into `AiUnavailableException(reason)`:
- timeouts, and refused or reset connections;
- any non-2xx reply;
- a body it can't parse, or one missing `choices`/`data`;
- the wrong number of vectors, or vectors that aren't 768 long;
- **a chat `finish_reason` other than `stop`.** A reply cut off by the token limit is a partial answer.

- **Pipeline:** temporary failure (D5). `Ready` is written only by the finish transaction after every embedding succeeded, so an outage can't mark a document `Ready`.
- **Ask:** `503 AI service unavailable, try again.` The ask path writes nothing, and the response is built only after the full reply passes D9, so there's nothing partial to return and nothing to roll back.

### D11 — Only `Ready` documents are searched, and the scope is checked before any AI call (PRD D7, Section 8)

Checks, in order:

1. Validate the input (Q4).
2. If `documentIds` is given and any id doesn't exist (or isn't a valid UUID): `404 Document not found.`
3. If `documentIds` is given and none is `Ready`: `409 Document not ready yet.`
4. If no ids are given and no document is `Ready`: `409 Document not ready yet.`
5. Otherwise, search the `Ready` ids. Named ids that aren't ready go in `notReadyDocumentIds` (Q3).

`Dead` documents count as not ready. The message is the PRD's, even though they'll never become ready.

### D12 — The seven PRD messages map to these status codes (PRD 7.6)

| Message | Status | When |
|---|---|---|
| `Unsupported file type.` | 415 | Extension not `.pdf`/`.md`/`.markdown`/`.txt`, or a `.pdf` without `%PDF-` at the start |
| `File too large.` | 413 | Over 10 MB |
| `Document not found.` | 404 | Unknown or malformed id, in the path or in `documentIds` |
| `Document not ready yet.` | 409 | D11 rules 3 and 4 |
| `I couldn't find this in your documents.` | 200, as `answer` | D8 cutoff, `NOT_FOUND`, or no valid citation |
| `AI service unavailable, try again.` | 503 | D10 |
| `Missing or wrong API key.` | 401 | Header missing or not equal to the configured key |

Every error body is `{"error": "<message>"}`.

---

## Engineering calls (for visibility; flag any you disagree with)

**A1 — `JdbcClient` with hand-written SQL, no JPA.** Every statement that carries a guarantee (`ON CONFLICT`, `SKIP LOCKED`, fenced updates, the vector search) is SQL you can read in the repository class. Rows are Java records. With JPA, these would be native queries anyway, and loading a `Document` entity would risk pulling 10 MB of `content` into memory for a status check.

**A2 — An OpenAI-compatible HTTP client, not Spring AI.** Ollama serves the OpenAI API at `/v1`, and so do OpenAI, vLLM, LM Studio and Groq. Swapping provider is `base-url`, `api-key` and `model` in config (PRD 7.5). The two calls needed are about 100 lines with every timeout visible. Spring AI would add auto-configuration and an abstraction layer to explain in an interview. A provider must return 768-dimension vectors. OpenAI's `text-embedding-3-small` can, with a `dimensions: 768` request field; adding that field is a one-line change if that provider is ever used.

**A3 — A plain servlet filter for the API key, not Spring Security.**
- One static key needs one `OncePerRequestFilter`, registered first and applied to every path, health checks included (PRD 7.5: "every request").
- It compares with `MessageDigest.isEqual`, which takes constant time.
- The app refuses to start if `DOCQA_API_KEY` is blank.
- The filter runs before Spring reads the multipart body, so an unauthenticated upload is never read or stored.

**A4 — All times come from the database clock.** Leases, retries and timestamps use `now()`, never the JVM clock, so app instances with different clocks can't disagree about an expired lease.

**A5 — Status is text with a `CHECK`, not a PostgreSQL enum.** It's simpler to bind from JDBC and to extend in a migration. It's stored uppercase (`READY`), and the API shows the PRD's names (`Ready`) through `@JsonValue`.

**A6 — Tokens are counted with JTokkit's `cl100k_base`.** It's pure Java, with no native libraries. It isn't `nomic-embed-text`'s own tokenizer (BERT WordPiece), but the counts are close for English, and 120-token chunks are far below the model's context, so the difference can't cause truncation.

**A7 — `nomic-embed-text` gets its task prefixes.** Chunks are embedded as `search_document: …` and questions as `search_query: …`, which the model was trained with and which noticeably improve retrieval. Both prefixes are config, so another provider can set them to empty.

**A8 — No retries inside AI calls.**
- **Pipeline:** the worker's durable backoff already retries. A second layer inside the call would multiply waits and hide failures from `attempt_count` and `last_error`.
- **Ask:** a retry would double the worst-case wait on an already slow call. A fast, clear `503` lets the caller decide.

**A9 — No jitter in the backoff.** There's one queue polled by a few workers, so there's no crowd of clients to spread out.

**A10 — Ollama's context is set to 8,192 tokens.** Ollama's OpenAI endpoint can't set the context size per request, and a prompt longer than the context is silently cut from the front, which would drop the grounding rules. The prompt is at most about 1,000 tokens with the tuned chunk size (5 × 120 plus instructions), and was designed for up to 3,000 (5 × 500). Compose sets `OLLAMA_CONTEXT_LENGTH=8192`, and the README tells host-Ollama users to do the same.

**A11 — Tests use the real database and a fake AI.**
- Every integration test runs on PostgreSQL with pgvector in Testcontainers (PRD 9).
- The AI is replaced by `FakeAiClients`:
  - embeddings hash each word into one of 768 buckets and normalize the result, so texts that share words get similar vectors;
  - failures can be scripted;
  - the chat stub cites the top source.
- WireMock sits in front of the real `OpenAiCompatibleClient` to prove the timeout, error and cut-off handling.
- One `@Tag("ollama")` test runs against real Ollama and is left out of the default build.
- The scheduler is off in tests (`docqa.worker.enabled=false`), and tests drive the worker directly so results are deterministic.

**A12 — The file type comes from the extension and the PDF's first bytes, not `Content-Type`.** `curl` and browsers set `Content-Type` inconsistently. A `.pdf` must start with `%PDF-`. Text encoding is checked while parsing (D5), so the upload stays fast.

**A13 — `lastError` stays after a later success.** A `Ready` document can show the error it recovered from, which matches PRD 6.3 ("the last error if there was one").

**A14 — The worker uses a scheduled poll, a semaphore and a bounded executor.**
- Every 2 seconds, it runs the D4 sweep.
- Then, while one of the 2 worker slots is free, it claims a document and hands it to a `ThreadPoolTaskExecutor`.
- It stops as soon as nothing is claimable.

There's no message broker. PostgreSQL is the queue (see `DECISIONS.md`).

---

## Implementation detail

Everything below is for the engineer building it.

### Grounding (checked on `chore/spec`, 2026-12-20)

**Repository**
- `main` has no commits. The tree holds `PRD.md`, `CLAUDE.md` and this file. There's no `CODEBASE_CONTEXT.md`, `README.md` or `DECISIONS.md` yet.
- `CLAUDE.md` was adapted from an earlier project. It now uses the `com.docqa` package, `main`, and Testcontainers instead of H2.

**Local environment**

| Tool | Found | Needed |
|---|---|---|
| Java | JDK 21.0.6 (Oracle), JRE 8, JDK 11 | JDK 21 (LTS), already installed. The app image builds with `eclipse-temurin:21` |
| Maven | 3.9.14 | Fine. The Maven Wrapper pins it in the repo |
| Docker | Docker Desktop, engine 29.10.2 | Fine. Unit tests run with `./mvnw test`; `*IT` integration tests run under Maven Failsafe with `./mvnw verify` |
| Ollama | 0.40.22 on the host, **no models** | `nomic-embed-text` and the chat model, or Compose pulls them (Q2) |

**Versions (latest releases on Maven Central and Docker Hub, 2026-12-20)**

| Dependency | Version |
|---|---|
| `spring-boot-starter-parent` | 4.2.1 (Jackson 3; Flyway has its own starter in Boot 4) |
| `flyway-database-postgresql` | managed by Boot (latest 13.15.0) |
| `org.apache.pdfbox:pdfbox` | 3.0.8 |
| `com.knuddels:jtokkit` | 1.1.0 |
| `org.testcontainers:testcontainers-postgresql` | 2.0.5 (Testcontainers 2 artifact names) |
| `org.wiremock:wiremock-standalone` | 3.13.3 (latest stable; 4.x is beta) |
| `org.awaitility:awaitility` | 4.4.1 |
| Database image | `pgvector/pgvector:1.0.0-pg17` (pinned; `iterative_scan` needs ≥ 0.8) |

Vectors are passed as text (`CAST(:v AS vector)`), so the `com.pgvector:pgvector` driver library isn't needed.

**Boot 4 notes**
- Flyway needs `spring-boot-starter-flyway`, not just `flyway-core`.
- The web starter is `spring-boot-starter-webmvc`.
- Testcontainers' `@ServiceConnection` comes from `spring-boot-testcontainers`.
- **The JVM runs in UTC.** On this machine the JVM's default zone is `Asia/Calcutta`, which pgjdbc sends when it connects, and the PostgreSQL 17 image rejects that legacy name. `main` sets UTC, and the `argLine` property does the same for Surefire and Failsafe. Every timestamp is `timestamptz` mapped to `Instant`, so behaviour is unchanged.

### Fixed by the PRD

- **File types:** PDF, Markdown and plain text. Anything else is rejected.
- **Size limit:** 10 MB.
- **Duplicates:** same content, not same name.
- **Statuses:** exactly `Uploaded`, `Parsing`, `Chunking`, `Embedding`, `Ready`, `Failed`, `Dead`. Every document ends `Ready` or `Dead`.
- **Workers and retries:**
  - never two workers on one document;
  - a crashed job is picked up after its lease, and the lease defaults to 5 minutes;
  - 5 attempts with a growing wait;
  - empty or unreadable files go straight to `Dead`.
- **Embeddings:** `nomic-embed-text` with 768 dimensions, stored with pgvector in PostgreSQL.
- **Answers:**
  - built only from `Ready` documents, with citations to document, chunk and page;
  - "I couldn't find this in your documents." when nothing is relevant;
  - never half an answer.
- **Access and messages:**
  - one static API key on every request;
  - the AI provider is chosen by config;
  - the seven user-facing messages, word for word.
- **Not in scope:** accounts, frontend, streaming, chat history, editing or deleting, OCR, prompt tuning, hosting.

---

### Slice 1 — Infrastructure, API key and idempotent upload

Branch `feat/upload`, off `main` once this spec is committed.

#### Phase 1 — Scaffold

**Task 1. Maven project.**
- `pom.xml`: Boot 4.2.1 parent, `<java.version>21</java.version>`, generated with Spring Initializr.
- Dependencies: `spring-boot-starter-webmvc`, `-jdbc`, `-flyway`, `-validation`, `flyway-database-postgresql`, `postgresql`.
- Test dependencies: `spring-boot-starter-test`, `spring-boot-testcontainers`, `testcontainers-postgresql`, `testcontainers-junit-jupiter`, `awaitility`.
- Also: the Maven Wrapper, `DocqaApplication`, and `application.yml` with the config below.
- `config/DocQaProperties`, a validated `@ConfigurationProperties` record.
- The multipart limits: `spring.servlet.multipart.max-file-size=10MB` and `max-request-size=11MB` (room for multipart overhead).
- `server.tomcat.max-swallow-size=20MB`, so Tomcat sends the `413` instead of resetting the connection.

Commit: `Scaffold project`.

**Task 2. Compose and image.**
- `docker-compose.yml` with `postgres` (`pgvector/pgvector:1.0.0-pg17`, volume `pgdata`, `pg_isready` healthcheck) and `app`.
- A multi-stage `Dockerfile` (`eclipse-temurin:21-jdk` to build, `eclipse-temurin:21-jre` to run, port 8080).
- `.env.example` and `.gitignore`.
- `DOCQA_API_KEY` defaults to `local-dev-key` in Compose, so the README needs no setup.

Commit: `Add Docker Compose`.

```yaml
docqa:
  api-key: ${DOCQA_API_KEY}
  worker:
    enabled: true
    concurrency: 2
    poll-interval: 2s
    lease-duration: 5m
    max-attempts: 5
    backoff-base: 30s
    backoff-cap: 10m
  chunking:
    max-tokens: 120
    overlap-tokens: 20
  retrieval:
    top-k: 5
    min-similarity: 0.60
  ai:
    base-url: ${DOCQA_AI_BASE_URL:http://localhost:11434/v1}
    api-key: ${DOCQA_AI_API_KEY:}
    connect-timeout: 5s
    embedding:
      model: ${DOCQA_EMBEDDING_MODEL:nomic-embed-text}
      dimensions: 768
      batch-size: 32
      read-timeout: 60s
      document-prefix: "search_document: "
      query-prefix: "search_query: "
    chat:
      model: ${DOCQA_CHAT_MODEL:llama3.2:3b}
      read-timeout: 120s
      max-tokens: 1024
```

Acceptance: `./mvnw verify` passes, including `DocqaApplicationIT` (context load and Flyway against Testcontainers), and `docker compose up -d --build` starts the app.

#### Phase 2 — Schema

**Task 3.** `V1__create_documents.sql`:

```sql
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
    CONSTRAINT documents_status_check        CHECK (status IN ('UPLOADED','PARSING','CHUNKING','EMBEDDING','READY','FAILED','DEAD')),
    CONSTRAINT documents_size_check          CHECK (size_bytes >= 0),
    CONSTRAINT documents_attempt_check       CHECK (attempt_count >= 0),
    CONSTRAINT documents_lease_check         CHECK ((lease_token IS NULL) = (lease_expires_at IS NULL))
);

CREATE INDEX idx_documents_pending ON documents (next_retry_at, created_at) WHERE status IN ('UPLOADED', 'FAILED');
CREATE INDEX idx_documents_leased  ON documents (lease_expires_at)          WHERE status IN ('PARSING', 'CHUNKING', 'EMBEDDING');
```

- `gen_random_uuid()` is built into PostgreSQL 13+.
- The two partial indexes keep the claim query's two branches cheap as `Ready` rows pile up.
- `documents_lease_check` makes "token without expiry" impossible.

Commit: `Add documents table`.

#### Phase 3 — Row model and repository

**Task 4.** The row model:
- `document/DocumentStatus` enum: `UPLOADED … DEAD`, with `@JsonValue` returning the PRD name.
- `document/FileType` enum: `PDF, MARKDOWN, TEXT`.
- `document/DocumentRow` record: every column except `content` and `lease_token`.
- `document/NewDocument` record: the inserted fields (filename, file type, size, hash, bytes).

Commit: `Add document model`.

**Task 5.** `document/DocumentRepository` (`JdbcClient`):
- `Optional<UUID> insertIfAbsent(NewDocument)`: the D1 statement.
- `Optional<DocumentRow> findByHash(String hash)`.
- `Optional<DocumentRow> findById(UUID id)`, which never selects `content`.

Commit: `Add document repository`.

#### Phase 4 — DTOs and mapper

**Task 6.** The DTOs and mapper:
- `dto/DocumentResponse { id, filename, fileType, sizeBytes, status, attemptCount, lastError, nextRetryAt, createdAt, updatedAt }`.
- `dto/ErrorResponse { error }`.
- `mapper/DocumentMapper.toResponse(DocumentRow)`, with a null guard.

Commit: `Add document response and mapper`.

#### Phase 5 — Services

**Task 7.** File type and hash helpers:
- `document/FileTypeDetector.detect(String filename, byte[] content)` returns a `FileType` or throws `UnsupportedFileTypeException` (A12). An empty `.pdf` skips the magic-byte check so it reaches the pipeline and goes to `Dead` (PRD 8).
- `error/ApiException`: a base class carrying the HTTP status and the PRD message. `UnsupportedFileTypeException` (415) and `DocumentNotFoundException` (404) extend it.
- `document/ContentHasher.sha256Hex(byte[])`.

Commit: `Add file type detection and hashing`.

**Task 8.** `document/DocumentService`:
- `UploadResult upload(MultipartFile)` returns `(DocumentResponse document, boolean created)`. Only the base name of the uploaded filename is stored (no client paths). An empty file is accepted: it goes to `Dead` in the pipeline (PRD 8). A missing part never reaches the service: Spring rejects it first (task 10).
- `DocumentResponse get(String id)` throws `DocumentNotFoundException` for an unknown or malformed id.

Commit: `Add upload service`.

#### Phase 6 — API key, errors and endpoints

**Task 9.** The API key:
- `security/ApiKeyFilter`, a `OncePerRequestFilter` registered through a `FilterRegistrationBean` at `Ordered.HIGHEST_PRECEDENCE`.
- It writes the `401` body itself, because exception handlers don't run for filters.
- The startup check that `docqa.api-key` isn't blank is the `@NotBlank` on `DocQaProperties` (task 1).

Commit: `Add API key filter`.

**Task 10.** Errors and endpoints:
- `error/GlobalExceptionHandler` with D12's mappings:
  - `ApiException` → its own status and message (415, 404, and later 409 and 503);
  - `MaxUploadSizeExceededException` → 413 `File too large.`;
  - `MissingServletRequestPartException` and `MultipartException` (not a multipart request) → 400 `File is required.`;
  - Spring's own errors (unknown path, wrong method) keep their status, with the reason phrase as the message (`Not Found.`), so every error has the same shape;
  - anything else → 500 `Internal error.`, logged with the stack trace.
- `document/DocumentController`:
  - `POST /documents` (part `file`) returns `202` with `Location: /documents/{id}`, or `200` for a duplicate;
  - `GET /documents/{id}`.

Commit: `Add document endpoints`.

#### Phase 7 — Tests

**Task 11.** Base class and unit tests:
- Unit tests:
  - `FileTypeDetectorTest`: each allowed extension, mixed case, unknown extension, a `.pdf` without the magic bytes, an empty `.pdf`, a file with no extension;
  - `ContentHasherTest`: known SHA-256 values;
  - `DocumentServiceTest` (Mockito, real detector and mapper as `@Spy`): new vs duplicate, what is inserted, rejection before any database call, malformed id.

  Commit: `Add upload unit tests`.
- `IntegrationTest` base class: Testcontainers PostgreSQL (`pgvector/pgvector:1.0.0-pg17`, `@ServiceConnection`), shared through Spring's test-context cache; `@SpringBootTest(webEnvironment = RANDOM_PORT)`; `docqa.worker.enabled=false`; `TRUNCATE documents CASCADE` before each test (which also clears chunks from Slice 2 on); HTTP helpers built on `RestClient`. `DocqaApplicationIT` extends it.

  Commit: `Add integration test base`.

**Task 12.** `UploadIT` and `AuthIT`, through HTTP with a `RestClient`:
- `UploadIT`:
  - a new file gives `202`, `Uploaded`, attempt 0 and a `Location` header;
  - the same bytes again give `200` with the same id and one row;
  - a renamed copy gives the same id;
  - one changed byte gives a new id;
  - **16 threads released by a `CountDownLatch` upload the same bytes: one row, one distinct id across all 16 responses, and a mix of one `202` and fifteen `200`s**;
  - `.docx` gives `415`;
  - a `.pdf` with text content gives `415`;
  - 10 MB + 1 byte gives `413`;
  - no file part gives `400`;
  - an unknown id gives `404`;
  - `GET /documents/not-a-uuid` gives `404`;
  - exactly 10 MB is accepted, an empty file is accepted, and an unknown path keeps the `{"error": ...}` shape.
- `AuthIT`, for each endpoint (including `/ask` and `/`, which don't exist yet, proving the filter runs first):
  - no header gives `401`;
  - a wrong key gives `401`;
  - an upload with a wrong key writes no row.

Commit: `Add upload and auth tests`.

**Task 13.** `CODEBASE_CONTEXT.md`: architecture, packages, the V1 migration, rules (A1, A3, A4) and the next migration number.

Commit: `Add codebase context`.

Acceptance for Slice 1: the full suite passes. Upload criteria 2, 3 and 4 are covered. Criterion 1's "later reaches `Ready`" is covered in Slice 2 (task 26).

---

### Slice 2 — The resilient background pipeline

Branch `feat/pipeline`, stacked on `feat/upload`.

#### Phase 8 — Schema

**Task 14.** `V2__create_document_chunks.sql`:

```sql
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
```

- The unique constraint is also the index for "chunks of a document".
- `ON DELETE CASCADE` costs nothing now and is correct if deletion is added later.
- `embedding` is `NOT NULL` under Q1 (a). Under (b) it becomes nullable.

Commit: `Add chunks table`.

`ChunkSchemaIT` checks the migration on real pgvector: a 768-dimension vector is stored, 767 is rejected, a duplicate chunk index and a backwards page range are rejected, deleting a document deletes its chunks, cosine distance ranks the closer vector first, and the HNSW `vector_cosine_ops` index exists.

Commit: `Add chunk schema tests`.

#### Phase 9 — AI client

**Task 15.** The AI client:
- `ai/EmbeddingClient { List<float[]> embed(List<String> inputs) }`.
- `ai/ChatClient { String complete(String system, String user) }`.
- `ai/AiUnavailableException`: a plain `RuntimeException` carrying a short reason (used for `last_error`). It is not an `ApiException`: the ask path maps it to the PRD's `503` message in Slice 3.
- `dto/ai/*`: the OpenAI wire format as records (`EmbeddingRequest`, `EmbeddingResponse`, `ChatRequest`, `ChatMessage`, `ChatResponse`). Commit: `Add AI request and response shapes`.
- `ai/OpenAiCompatibleClient` implements both:
  - `POST {base-url}/embeddings` with `{model, input: [...]}`, reading `data[i].embedding`;
  - `POST {base-url}/chat/completions` with `{model, messages, temperature: 0, max_tokens, stream: false}`, reading `choices[0].message.content` and `finish_reason`;
  - every D10 check;
  - `Authorization: Bearer` only when `api-key` is set.
  - vectors are returned in input order (sorted by `index`).
- `OpenAiCompatibleClient.create(DocQaProperties.Ai)` builds two `RestClient`s (embedding and chat read timeouts) on one JDK `HttpClient` pinned to HTTP/1.1 with the connect timeout. `config/AiClientConfig` exposes it as the bean behind both interfaces. Tests call `create` directly.
- Note: Spring 7's `JdkClientHttpRequestFactory` enforces the read timeout by cancelling the request, so a timeout surfaces as `Request cancelled`.

Commit: `Add AI client`.

Tests (WireMock, no Spring context), split by concern:
- `OpenAiCompatibleClientEmbeddingTest`: request body and bearer header, no header without a key, input order, empty input makes no call, wrong vector count, missing `data`, wrong vector size.
- `OpenAiCompatibleClientChatTest`: request body (`temperature 0.0`, `max_tokens`, `stream false`, system + user), answer returned on `stop`, failure on `length` or a missing `finish_reason`, no choices, no content.
- `OpenAiCompatibleClientFailureTest`, for both calls: 500, 404, 429, a 5 s delay (fails after the read timeout, not before), connection reset, empty reply, unreadable body, nothing listening.

Commit: `Add AI client tests` (includes the WireMock dependency).

**Task 16.** Compose gains:
- `ollama` (`ollama/ollama:0.40.25`, volume `ollama`, `OLLAMA_CONTEXT_LENGTH=8192`, healthcheck `ollama list`). Its port is **not** published: the app reaches it on the Compose network, and a host Ollama already on 11434 doesn't clash;
- `ollama-init`, a one-shot that pulls `nomic-embed-text` and `${DOCQA_CHAT_MODEL}`;
- `DOCQA_AI_BASE_URL` defaults to `http://ollama:11434/v1` on `app`, overridable in `.env` (host Ollama: `http://host.docker.internal:11434/v1`).

The app doesn't wait for the pull: documents uploaded meanwhile retry (404 model-not-found is temporary, D5).

Commit: `Add Ollama to Docker Compose`.

#### Phase 10 — Parsing and chunking

**Task 17.** Parsing:
- `pipeline/parse/PageText(Integer pageNumber, String text)`.
- `PermanentProcessingException`.
- `TextNormalizer`.
- `PdfParser`.
- `TextParser`.
- `DocumentParser`, which picks a parser by `FileType` and applies D5's permanent checks.

Commit: `Add text extraction`.

**Task 18.** Chunking:
- `pipeline/chunk/TokenCounter` (JTokkit).
- `Chunk(int index, String content, int tokenCount, Integer pageStart, Integer pageEnd)`.
- `Chunker`, the D7 algorithm.

Commit: `Add chunker`.

#### Phase 11 — Repositories

**Task 19.** `pipeline/LeaseRepository`, which reads the lease duration and the attempt limit from `DocQaProperties`:
- `Optional<Claim> claimNext()` (D3);
- `int sweepExhaustedLeases()` (D4);
- `ClaimedContent loadContent(Claim)` (fenced, returns the file type and bytes);
- `void advance(Claim, DocumentStatus from, DocumentStatus to)`;
- `void renew(Claim)`;
- `void markFailed(Claim, String error, long delaySeconds)`;
- `void markDead(Claim, String error)`;
- `void markReady(Claim)`, the fenced `UPDATE` that opens D6's finish transaction.

Each fenced method throws `LeaseLostException` on 0 rows.

Commit: `Add lease repository`.

**Task 20.** Chunk repository:
- `pipeline/ChunkRepository.replaceChunks(UUID documentId, List<EmbeddedChunk>)`: delete, then a JDBC batch insert. It uses `JdbcTemplate.batchUpdate`, because `JdbcClient` has no batch API. `VectorLiteral` writes the `[0.1,0.2,…]` text.
- The document query gains `chunkCount` (a subquery, so `findById` and `findByHash` both return it), and `DocumentResponse` and `DocumentMapper` gain the field. These are bundled, because the response change doesn't compile without the query.

Commit: `Add chunk repository`.

#### Phase 12 — Services

**Task 21.** `pipeline/Backoff.delaySeconds(int attempt)`, the D5 formula.

Commit: `Add backoff`.

**Task 22.** `pipeline/DocumentProcessor.process(Claim, String workerId)`, not `@Transactional`:
1. Load the content.
2. Parse, then advance to `CHUNKING`.
3. Chunk, then advance to `EMBEDDING`.
4. Embed in batches with the document prefix, renewing the lease after each.
5. Finish through `TransactionTemplate`, running D6's statements in order.

Failures:
- `PermanentProcessingException` calls `markDead`.
- `LeaseLostException` is logged and dropped.
- Any other exception calls `markDead` on the last attempt, otherwise `markFailed` with the D5 backoff.

Each step logs one info line with `documentId`, `attempt` and `workerId`.

Commit: `Add document processor`.

**Task 23.** `pipeline/DocumentWorker`, scheduled when `docqa.worker.enabled`:
- `pollOnce()`: sweep, then claim while a semaphore permit is free, and submit to the executor (A14). The bean always exists, so tests can call `pollOnce()` with scheduling off.
- `config/WorkerConfig`: a `ThreadPoolTaskExecutor` with `core = max = concurrency` and the default queue, and a nested `@EnableScheduling` `SchedulingConfigurer` that only loads when `docqa.worker.enabled=true` and registers `pollOnce()` with a fixed delay of `poll-interval`. The semaphore is the real limit. A queue of 0 was dropped: a task releases its permit in `finally` a moment before its thread is free again, so a new claim could be rejected in that gap.
- On shutdown, the executor waits up to 30 seconds. Anything still running after that is recovered by its lease.

Commit: `Add document worker`.

#### Phase 13 — Tests

**Task 24.** Unit tests:
- `PdfParserTest`: a two-page PDF built with PDFBox in the test gives page numbers 1 and 2; a blank-page PDF gives a permanent error; corrupt bytes give a permanent error.
- `TextParserTest`: a BOM is stripped; invalid UTF-8 gives a permanent error; `\u0000` is removed.
- `ChunkerSizeTest`: no chunk exceeds `max-tokens`; an oversized sentence is hard-split.
- `ChunkerOverlapTest`: the overlap is whole units of at most `overlap-tokens`.
- `ChunkerPageTrackingTest`: a chunk across a page break records both pages.
- `TextNormalizerTest` and `DocumentParserTest`: the normalization rules, and D5's empty and blank-text checks.
- `BackoffTest`: 30, 60, 120, 240, and the cap.
- The WireMock client tests below were written in Phase 9 (`OpenAiCompatibleClient{Embedding,Chat,Failure}Test`):
  - the request bodies and the bearer header;
  - vectors parsed;
  - the wrong vector count or size;
  - 500, 404 and 429;
  - a read timeout (fixed delay above the timeout);
  - a connection reset;
  - `finish_reason: length`;
  - a malformed body.

  Each failure must throw `AiUnavailableException`.

Commit: `Add pipeline unit tests`.

**Task 25.** `FakeAiClients` (A11) and `ClaimIT`:
- **Concurrent claims:** 50 `Uploaded` documents, 8 threads claiming in a loop from a shared start latch until nothing is left. Every claimed id is unique, and all 50 are claimed exactly once.
- **Lease holds:** a document leased in the future isn't claimable.
- **Expired lease:** an expired lease is claimable, with attempts + 1 and a new token.
- **Retry timing:** `Failed` with a future `next_retry_at` isn't claimable. Once it's due, it is.
- **Attempts used up:** an expired lease on attempt 5 isn't claimed, and the sweep makes it `Dead`.

Commit: `Add claim tests`.

**Task 26.** `PipelineIT` and `CrashRecoveryIT`:
- `PipelineIT`:
  - a Markdown file uploaded through the API reaches `Ready` after `pollOnce()` (Awaitility), with chunks, a chunk count and attempt 1;
  - a PDF gets page numbers on its chunks.
- `CrashRecoveryIT`:
  - **Recovery:** a document left in `EMBEDDING` with an expired lease and a dead worker's token reaches `Ready` on the next poll, with attempt 2 and `last_error` about the expired lease.
  - **Late worker:** worker A claims a document, its lease is expired by hand, worker B re-claims it, then A's finish writes nothing and B's finish succeeds. There is exactly one set of chunks.

Commit: `Add crash recovery tests`.

**Task 27.** `RetryIT` and `PermanentFailureIT`. Retries are made due with SQL rather than `backoff-base: 0s`, so every IT shares one Spring context and one container, and the real 30 s and 60 s delays can be checked:
- `RetryIT`:
  - the fake embedding always fails: after 5 polls the document is `Dead`, with attempt 5 and the AI error in `last_error`. The statuses go `Failed` four times, then `Dead`;
  - the fake fails twice, then works: the document is `Ready` on attempt 3;
  - `Ready` is never written while the AI fails, checked after each poll.
- `PermanentFailureIT`: an empty `.txt`, a whitespace-only `.txt`, a blank-page PDF, a corrupt PDF, a password-protected PDF and invalid UTF-8 are each `Dead` on attempt 1 with D5's message, and the embedding client is never called.

Commit: `Add retry tests`.

**Task 28.** `CODEBASE_CONTEXT.md`: the pipeline, the lease rules, V2 and the next migration number.

Commit: `Update codebase context for pipeline`.

Acceptance for Slice 2: the full suite passes. Processing criteria 1–3 and Upload criterion 1 are covered.

---

### Slice 3 — Grounded answers and documentation

Branch `feat/ask`, stacked on `feat/pipeline`.

#### Phase 14 — Repositories

**Task 29.** Repository methods for asking:
- `ask/ChunkSearchRepository.search(float[] query, List<UUID> documentIds, int topK, double maxDistance)`: D8's query, in a transaction that runs `SET LOCAL hnsw.iterative_scan = relaxed_order` first.
- `DocumentRepository`:
  - `Map<UUID, DocumentStatus> findStatuses(Collection<UUID> ids)`;
  - `boolean anyReady()`. Listing every `Ready` id was dropped: with no ids named, the search simply has no id filter, so a large library never becomes a huge `IN` list.
- `documentIds` is `null` for "every `Ready` document".

Commit: `Add chunk search`.

#### Phase 15 — DTOs and mapper

**Task 30.** The DTOs and mapper:
- `dto/AskRequest`:
  - `question`: `@NotBlank`, `@Size(max = 2000)`, with Q4's messages;
  - `documentIds`: `@Size(max = 50, message = "Too many documents.")`, a list of strings so a malformed (or `null`) id gives `404` rather than a parse error.
- `dto/AskResponse { answer, citations, notReadyDocumentIds }`.
- `dto/CitationResponse { source, documentId, filename, chunkIndex, pageStart, pageEnd, similarity, excerpt }`. The excerpt is the first 300 characters.
- `mapper/CitationMapper.toResponse(int source, ChunkMatch)`, with a null guard. It rounds the similarity to 3 decimals and adds `…` to a cut excerpt.

Commit: `Add ask DTOs and mapper`.

#### Phase 16 — Services

**Task 31.** Prompt and answer handling:
- `ask/PromptBuilder`: D9's system and user messages.
- `ask/AnswerParser.parse(String reply, int sourceCount)` returns a `ParsedAnswer(boolean found, String text, List<Integer> cited)` (D9 checks 1–4). Out-of-range markers are also removed from the answer text, so it never shows `[7]` when 5 sources were sent. Markers are 1–3 digits.
- Both are static utility classes (no state, nothing to inject), like the parsers.

Commit: `Add prompt builder and answer parser`.

**Task 32.** `ask/AskService.ask(AskRequest)`:
1. Resolve the scope (D11).
2. Embed the question with the query prefix.
3. Search. Return not-found if nothing passes.
4. Chat.
5. Parse the reply. Return not-found if the parser says so.
6. Map the citations.

`AiUnavailableException` propagates. There are no writes.

Commit: `Add ask service`.

#### Phase 17 — Endpoint

**Task 33.** `ask/AskController`: `POST /ask`. `GlobalExceptionHandler` gains:
- `DocumentNotReadyException` → 409;
- `AiUnavailableException` → 503;
- `MethodArgumentNotValidException` → 400 with the field's message (the alphabetically first, if several fail);
- `HttpMessageNotReadableException` → 400 `Invalid request body.`.

Commit: `Add ask endpoint`.

#### Phase 18 — Tests

**Task 34.** Unit tests:
- `AnswerParserTest`:
  - `NOT_FOUND` in various forms;
  - out-of-range markers are dropped;
  - no markers gives not-found;
  - citations are de-duplicated in order of first appearance.
- `PromptBuilderTest`: numbering and page labels.

Commit: `Add prompt and answer tests`.

**Task 35.** `AskIT` and `AskAiFailureIT`:
- `AskIT`, with `FakeAiClients` and documents processed through the real pipeline:
  - **Known question:** a known question on a small two-topic document cites the expected chunk index and page;
  - **Uncovered question:** an uncovered question gives the not-found answer with `[]` citations, and the chat fake records zero calls;
  - **Model gives up:** a chat fake replying `NOT_FOUND` gives not-found;
  - **No citation:** a chat fake replying without markers gives not-found;
  - **Document filter:** filtering to one document never cites another;
  - **Errors:**
    - an unknown id gives `404`;
    - a malformed id gives `404`;
    - an `Uploaded` id gives `409`;
    - no `Ready` documents at all gives `409`;
    - a mix of ready and not-ready ids searches only the `Ready` one and lists the other.
- `AskAiFailureIT`, with the real `OpenAiCompatibleClient` pointed at WireMock. `FakeAiClients` loads only when `docqa.test.fake-ai` isn't `false`, so this class sets it to `false` and gets its own context. A working-AI case proves the setup reaches the chat call:
  - the embedding call returning 500 gives `503`;
  - a chat read timeout gives `503`;
  - a connection reset gives `503`;
  - `finish_reason: length` gives `503`.

  Each body is exactly `{"error":"AI service unavailable, try again."}`, with no `answer` field.

Commit: `Add ask tests`.

#### Phase 19 — Real-model check (gates "done")

**Task 36.** Against local Ollama, with the Q2 setup:
- Add `samples/` (a short Markdown handbook and a 3-page PDF).
- Record the similarities for 10 answerable and 10 unanswerable questions.
- Set `min-similarity` between the two groups.
- Confirm the chat model follows the citation format.
- Add `OllamaSmokeIT` (`@Tag("ollama")`, excluded by default, run with `./mvnw verify -Pollama`).
- Record the numbers for `DECISIONS.md`.

Commit: `Add samples and Ollama smoke test`.

#### Phase 20 — Docs

**Task 37.** Finish `README.md` (a status-only version was added during Slice 1):
- the 3-command start: `git clone …`, `cd DocQA`, `docker compose up -d --build`;
- a `curl` upload of `samples/handbook.md`, a status check, a question with citations, and an uncovered question;
- the host-Ollama option and the test commands.

Run it word for word on a clean checkout before committing.

Commit: `Complete README`.

**Task 38.** `DECISIONS.md`, covering at least PRD 9's list in plain language:
- pgvector versus a separate vector database;
- chunk size and overlap, with task 36's numbers;
- the lease and pickup approach;
- the similarity threshold;
- AI failure handling;
- also D1, D6 and A1–A3, so the six interview questions each have a written answer.

Commit: `Add decisions`.

**Task 39.** `CODEBASE_CONTEXT.md`: the ask path and the final config.

Commit: `Update codebase context for ask`.

Acceptance for Slice 3: the full suite passes, the smoke test passes locally, and the README works as written.

---

### PRD acceptance criteria to tasks

| PRD criterion | Tasks |
|---|---|
| Upload 1. New file → id with `Uploaded`, later `Ready` | 12, 26 |
| Upload 2. Same file twice → one document | 12 |
| Upload 3. Same file at the same moment → one document | 12 |
| Upload 4. Unsupported type rejected with a clear message | 12 |
| Processing 1. Two workers never process the same document | 25, 26 (late-worker case) |
| Processing 2. Worker killed halfway → picked up after lease → `Ready` | 26 |
| Processing 3. Keeps failing → `Dead` after max attempts, error stored | 27 |
| Asking 1. Known question cites the expected piece | 35, 36 |
| Asking 2. Uncovered question → not-found message, no citations | 35 |
| Asking 3. Failing AI → clear error, no partial answer | 24, 35 |
| Owner 1. README runs as written in 3 commands with `curl` | 37 |
| Owner 2. `DECISIONS.md` covers the five listed topics | 38 |
| Owner 3. Six questions answered without notes | PRD milestone 2, supported by 38 |
| PRD 7.5. Every request needs the key | 12 |
| PRD 8. Not-ready and none-ready questions | 35 |

### API endpoints

| Method | Path | Auth |
|---|---|---|
| POST | `/documents` (multipart, part `file`) | `X-API-Key` |
| GET | `/documents/{id}` | `X-API-Key` |
| POST | `/ask` | `X-API-Key` |

Example `GET /documents/{id}`:

```json
{
  "id": "6f1c2a4e-…",
  "filename": "handbook.pdf",
  "fileType": "PDF",
  "sizeBytes": 183422,
  "status": "Ready",
  "attemptCount": 1,
  "lastError": null,
  "nextRetryAt": null,
  "chunkCount": 42,
  "createdAt": "2026-12-20T10:15:30Z",
  "updatedAt": "2026-12-20T10:16:02Z"
}
```

Example `POST /ask`:

```json
{ "question": "How many vacation days do new employees get?", "documentIds": ["6f1c2a4e-…"] }
```

```json
{
  "answer": "New employees get 20 vacation days per year [1].",
  "citations": [
    {
      "source": 1,
      "documentId": "6f1c2a4e-…",
      "filename": "handbook.pdf",
      "chunkIndex": 7,
      "pageStart": 4,
      "pageEnd": 4,
      "similarity": 0.81,
      "excerpt": "Full-time employees receive 20 days of paid vacation…"
    }
  ],
  "notReadyDocumentIds": []
}
```

### Out of scope (tracked, not built)

- From PRD 4: accounts, a frontend, streaming, chat history, editing or deleting documents, OCR, prompt tuning, public hosting.
- Resuming partial embeddings, unless Q1 is (b).
- Defending against prompt injection beyond D9's checks. A document can contain text that tries to steer the model. The citation check limits the damage, and `DECISIONS.md` lists it as a known limit.
- Re-embedding when the embedding model changes. That needs a new migration and a reprocessing job.
- Metrics and tracing beyond structured logs.

### Sequencing

- This spec and the updated `CLAUDE.md` are committed first on `chore/spec`, which becomes `main`'s first commit (when you ask for the commit).
- Slice 1 (`feat/upload`) → Slice 2 (`feat/pipeline`, stacked) → Slice 3 (`feat/ask`, stacked). Each slice's PR targets the branch below it, so its diff shows only that slice.
- Within a slice, phases run in order. In Slice 2, Phase 9 (AI client) and Phase 10 (parsing and chunking) don't depend on each other.
- Tests follow the code they cover, inside the same slice.
- Phase 19 gates calling the build done. Phase 20 is last.

| Question | Status | Blocks |
|---|---|---|
| Q1 redo vs resume after a crash | Open; default (a), redo | Nothing; (b) changes tasks 14, 20, 22, 26 |
| Q2 Ollama in Compose vs on the host | Open; default (a), Compose | Nothing; (b) changes tasks 16, 37 |
| Q3 `202`/`200` on upload, partly ready questions | Open; default as written | Nothing |
| Q4 validation messages | Open; default as proposed | Nothing |
| Chat model (PRD open question) | `llama3.2:3b` checked on 2026-12-24 against real Ollama: it cites `[1]` and answers `NOT_FOUND` when the source lacks the answer. Cold first call 78 s (inside the 120 s timeout), warm 5 s. Final confirmation in task 36 | Task 36 |
| Docker engine working | Needed from you | Running integration tests (`./mvnw verify`) |
