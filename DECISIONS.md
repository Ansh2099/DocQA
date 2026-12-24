# Decisions

The main design trade-offs in DocQA, in plain language. The formal versions, with the exact SQL, are in [`SPEC.md`](SPEC.md) (decision numbers in brackets).

## pgvector instead of a separate vector database (D2, D8)

DocQA stores embeddings in PostgreSQL with the pgvector extension, in the same database as the documents.

- **One transaction covers status and vectors.** A document becomes `Ready` in the same commit that writes its chunks and embeddings. With a separate vector store (Pinecone, Qdrant, Weaviate), that would be two systems to keep in sync. A crash between "vectors written" and "status updated" would leave searchable chunks of a document that isn't `Ready`, or a `Ready` document with no vectors.
- **Filtering is a `WHERE` clause.** "Only `Ready` documents, only these ids" is a join on `documents`, not a metadata filter duplicated into another system.
- **One thing to run, back up and explain.** Compose starts one database. Tests run against the same image (`pgvector/pgvector`) through Testcontainers.
- **Scale is fine for this product.** An HNSW index (`vector_cosine_ops`, `m = 16`, `ef_construction = 64`) answers nearest-neighbour queries in milliseconds up to millions of chunks. A dedicated vector database starts to pay off at far larger collections, or when vectors are shared across many services.

**Given up:** managed scaling and some advanced vector features (hybrid sparse/dense search, built-in re-ranking). Neither is needed for Phase 1.

## Chunk size and overlap (D7): 120 tokens, 20 overlap

Documents are split into chunks on paragraph boundaries, then sentence boundaries, then word boundaries as a last resort. Each chunk gets one embedding.

- **Too big** and one vector blurs several topics together: similarity to any single question drops, the wrong chunk can win, and citations get vague.
- **Too small** and a fact loses the context it needs ("it is 20 days" — what is?), and one answer gets spread over more chunks than the top 5 can hold.
- **Overlap** repeats the last whole sentences or paragraphs of a chunk at the start of the next one, so a fact near a boundary is whole in at least one chunk. It's never part of a word, and never the whole chunk.

The PRD suggests starting around 500 tokens and tuning on test documents. I measured the top-1 cosine similarity (real `nomic-embed-text`) of 10 questions the samples answer and 10 they don't, at four sizes:

| Max / overlap tokens | Chunks from `samples/` | Answerable: lowest – highest | Unanswerable: lowest – highest | Groups separate? |
|---|---|---|---|---|
| 500 / 80 | 3 | 0.481 – 0.792 | 0.439 – 0.629 | No. Two answerable questions matched the wrong chunk |
| 300 / 50 | 3 | 0.515 – 0.796 | 0.439 – 0.639 | No |
| 200 / 30 | 5 | 0.537 – 0.834 | 0.465 – 0.644 | No |
| **120 / 20** | **9** | **0.633** – 0.855 | 0.467 – **0.619** | **Yes**, and every answerable question hit the right section |

At 500 tokens the whole handbook was two chunks, so "Do I need a doctor's note?" scored 0.481 against a chunk that was mostly about vacation, remote work and equipment. At 120 tokens each policy section is roughly one chunk, so its vector is about one topic. The samples are written like real policy documents (short titled sections), which is the kind of document DocQA is for.

The overlap stays at about 16% of the chunk size. With sections of 60 to 90 tokens, a 20-token overlap rarely fits a whole paragraph, so in practice the samples have little overlap. In longer prose with shorter sentences it carries one or two sentences across.

**Trade-off:** smaller chunks mean more rows and more embedding calls per document, and a top-5 context of about 600 tokens instead of 2,500. For question-answering over policies, precision mattered more than context. Both numbers are config (`docqa.chunking.*`).

## The similarity threshold (D8): 0.60

Only chunks with cosine similarity ≥ 0.60 to the question are given to the model. If none pass, the answer is *"I couldn't find this in your documents."* and the model isn't called at all.

- From the table above (120-token chunks): the lowest answerable question scored 0.633, the highest unanswerable one 0.619.
- 0.60 sits just below the lowest answerable score, leaving a margin so a slightly different phrasing of a real question isn't rejected.
- The two near misses above 0.60 ("What is the company's parental leave policy?" 0.619, "When is the company holiday party?" 0.617) are on-topic for a handbook but not covered by it. They reach the model, which replies `NOT_FOUND` as instructed.
- End to end through `/ask` with `llama3.2:3b`, all 20 questions were right: 10 cited answers with the correct document and section, 10 not-found answers.

**Why a fixed threshold** (PRD D4): it's simple to explain and to test. A threshold relative to the best match would always pass *something*, which is exactly what must not happen for an unrelated question.

**Why the threshold isn't the only guard:** similarity measures "same topic", not "contains the answer". So there are three layers:

1. the threshold, which drops clearly unrelated questions without calling the model;
2. the prompt, which tells the model to use only the numbered sources and to reply exactly `NOT_FOUND` otherwise (temperature 0);
3. code, which rejects any reply without a valid `[n]` citation, so a model that ignores the rules can't slip an uncited answer through.

## Lease and pickup: how workers share documents (D3, D4, A14)

PostgreSQL is the queue. There's no message broker.

- **Pickup is one SQL statement.** It picks the oldest claimable document with `FOR UPDATE SKIP LOCKED` and, in the same statement, marks it `Parsing`, adds 1 to its attempt count and writes a new random **lease token** and a lease expiry 5 minutes ahead. Concurrent workers skip each other's locked rows, so two workers never get the same document, and nobody waits. It works the same across threads and across app instances.
- **The claim commits at once.** No lock or connection is held while the document is processed. The lease protects it instead.
- **Heartbeat.** The lease is pushed forward at each stage change and after each batch of embeddings, so a long document isn't mistaken for a dead one.
- **Crash recovery.** If a worker dies, its lease expires and the next pickup claims the document again, with attempt + 1 and a `lastError` saying the previous attempt stopped responding.
- **Fencing.** Every later write says `WHERE lease_token = <mine>`. A worker that was only paused (a long GC, a frozen VM) and wakes up after someone else took over updates zero rows, and stops. A token per claim, rather than a worker id, also stops a stale thread in the same process.
- **Attempts are counted at pickup**, so a file that crashes the JVM every time still reaches `Dead` after 5 attempts. A sweep marks documents `Dead` when their final attempt's lease expires.
- **Chunks and `Ready` commit together** (D6). The finish step updates the document to `Ready` (fenced) first, then replaces its chunks, in one transaction. A document is never `Ready` without its chunks, and a crash mid-way leaves nothing half-written. A retry redoes the work from the stored file.
- **Concurrency limit:** a semaphore of 2 slots per instance in front of a thread pool of the same size. A slot is taken before claiming, so a document is never claimed without a thread to work on it.

**Why not Kafka, RabbitMQ or SQS?** The document row already holds the status, attempt count, lease and retry time, and the API reads them directly. A broker would be a second source of truth to keep consistent with the database ("the message says process X, but X is already `Ready`"). At this scale, `SKIP LOCKED` is a well-understood, reliable queue with nothing extra to run.

**Why not hold a row lock while processing?** It would pin a database connection per worker for the length of the AI calls, and the lock would vanish with the connection anyway. A lease in a column survives restarts, is visible in `GET /documents/{id}`, and costs nothing while held.

## AI failures (D5, D10, A8)

Every AI problem becomes one exception, `AiUnavailableException`: refused or reset connections, timeouts (connect 5 s, read 60 s for embeddings and 120 s for answers), any non-2xx reply including "model not found" and rate limits, unreadable bodies, the wrong number or size of vectors, and an answer cut off by the token limit (`finish_reason` other than `stop`). Callers handle one case, whatever the cause.

- **While processing:** the document becomes `Failed` with the reason in `lastError`, and is retried after 30 s, 1 min, 2 min and 4 min (doubling, capped at 10 min). After 5 attempts it's `Dead`. If the AI comes back in time, the document ends `Ready`, keeping the error it recovered from visible. Unknown errors count as temporary too: retrying a bounded number of times is safer than giving up on the first surprise. Only files that can never work (empty, no text, unreadable PDF, not UTF-8) go straight to `Dead`.
- **While asking:** the user gets `503 AI service unavailable, try again.` The ask path writes nothing, and the reply isn't streamed: the response is built only after the whole answer has arrived and passed the citation checks. So there's never half an answer, and nothing to roll back.
- **No retries inside a call.** In the pipeline, the durable retry above already handles it, and an inner retry would multiply the waits and hide failures from `attemptCount`. When asking, a retry would double the worst-case wait on an already slow call; a fast, clear 503 lets the caller decide.
- **Seen for real:** a document uploaded while Compose was still downloading the embedding model went `Failed` twice ("model 'nomic-embed-text' not found"), then `Ready` on attempt 3.

## Duplicate uploads (D1)

The SHA-256 hash of the file's bytes has a unique constraint. Upload runs `INSERT … ON CONFLICT (content_hash) DO NOTHING RETURNING id`: the first upload inserts and gets `202`; any other upload of the same bytes, even at the same instant, inserts nothing and gets `200` with the existing document. The database enforces it, so there's no check-then-insert race. Tested with 16 concurrent uploads of one file: one document.

The file bytes are stored in the same row (`BYTEA`, 10 MB max), so the hash, the file and the status are written atomically. There's no file system to clean up after a crash.

## Plain SQL with `JdbcClient`, not JPA (A1)

Every guarantee above is a PostgreSQL feature (`ON CONFLICT`, `SKIP LOCKED`, fenced updates, vector search). With `JdbcClient`, each one is a readable SQL string in a repository class. With JPA they would be native queries anyway, and loading an entity could pull the 10 MB `content` column into memory for a status check.

## An OpenAI-compatible client, not Spring AI (A2)

Ollama serves the OpenAI API at `/v1`, and so do OpenAI, vLLM, LM Studio and Groq. One small client (two HTTP calls, every timeout and failure check visible) covers all of them; switching provider is `DOCQA_AI_BASE_URL`, `DOCQA_AI_API_KEY` and the model names. Spring AI would add auto-configuration and its own retry and timeout defaults to explain. The embedding model must produce 768-dimension vectors, because that size is part of the schema.

## A servlet filter for the API key, not Spring Security (A3)

There's one static key and no users. A single filter runs before everything else on every path, compares the `X-API-Key` header in constant time (`MessageDigest.isEqual`), and rejects with `401 Missing or wrong API key.` before any upload is read. The app refuses to start without a key. Spring Security earns its place when user accounts arrive.
