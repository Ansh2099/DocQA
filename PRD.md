# DocQA PRD

**Date:** Dec 16, 2026 · **Author:** @Anshpreet

## 1. Summary

DocQA lets a user upload documents and ask questions about them. Every answer comes only from those documents and shows exactly where it came from. If the documents don't hold the answer, DocQA says so instead of guessing.

Behind that simple surface is a processing pipeline built to survive crashes, retries, and failing AI services without losing work or doing it twice. Phase 1 is an API that runs locally, with no frontend.

## 2. Problem

* People ask AI chat tools about their own files and get confident answers that may not be in the file at all. They have no way to check where an answer came from.
* Most "chat with your PDF" projects break quietly. The same file gets processed twice, a crash halfway through leaves a document stuck forever, and a slow AI call returns half an answer.
* DocQA shows the opposite: a small product that is honest about what it knows and reliable when things fail.
* It is also a portfolio project. It has to show production backend judgment in Java and Spring, and its owner must be able to defend every decision in an interview.

## 3. Goals

* A user can upload a PDF, Markdown, or plain text file and gets back a document id and its status right away.
* Uploading the same file again, even at the same moment, never creates a second document.
* Every document moves through clear statuses and always ends `Ready` or `Dead`. Nothing stays stuck.
* A user can ask a question across all documents or a chosen few, and gets an answer with citations to the exact pieces and pages used.
* When nothing relevant is found, the answer is *"I couldn't find this in your documents."*
* A failing AI service never produces a half answer or a wrong status.
* Every design decision is written down plainly, so the owner can explain it without notes.

## 4. Non-goals (Phase 1)

* User accounts, sign up, or login. One API key protects the service.
* A frontend. DocQA is an API, used with `curl` or Postman.
* Streaming answers word by word.
* Chat history, or follow-up questions that remember earlier ones.
* Editing or deleting documents.
* Reading text from scanned images (OCR). Only PDFs with real text are supported.
* Tuning prompts or picking the "best" model. Any model behind the provider setting works.
* Hosting it publicly. Phase 1 runs locally with Docker Compose.

## 5. Users

* **Owner:** Builds and runs DocQA, and demos it in interviews.
* **API user:** Anyone holding the API key, using `curl` or Postman to upload documents and ask questions. In practice, the owner and the people he demos it to.

## 6. User flows

### 6.1 Upload a new document
1. The user sends a PDF, Markdown, or text file.
2. DocQA replies at once with a document id and the status `Uploaded`.
3. Processing runs in the background. The user checks the status until it shows `Ready`.

### 6.2 Upload the same file again
* DocQA returns the existing document: same id, current status, no new processing.
* This holds even when two uploads of the same file arrive at the same moment. Only one document ever exists.

### 6.3 Check a document
* The user asks for a document by id and sees its status, how many attempts processing has taken, and the last error if there was one.

### 6.4 Ask a question
1. The user sends a question, and can name the documents to search. Without names, every `Ready` document is searched.
2. DocQA replies with an answer and its citations: which document, which piece, and which page.

### 6.5 Ask something the documents don't cover
* The answer is *"I couldn't find this in your documents."* There are no citations, and nothing is made up.

### 6.6 Processing fails
* DocQA retries on its own, waiting longer each time.
* After the maximum number of attempts, the document is marked `Dead`, and its last error is visible when the user checks it.

### 6.7 The AI service is down while asking
* The user gets a clear "try again" error. Never half an answer.

## 7. Requirements

### 7.1 Upload
* Accepts PDF, Markdown, and plain text. Any other type is rejected with a clear message.
* Files above the size limit are rejected (decision **D8**).
* "The same file" means the same content, not the same name. A renamed copy is a duplicate. An edited file is a new document.
* The reply comes back right away. All processing happens in the background.

### 7.2 Processing and status
* Each document is always in exactly one status: `Uploaded`, `Parsing`, `Chunking`, `Embedding`, `Ready`, `Failed` (will retry), or `Dead` (gave up).
* A document is never processed by two workers at once.
* If processing crashes halfway, the document is picked up again automatically after a short wait and finishes.
* Temporary failures are retried, waiting longer each time. After the maximum number of attempts, the document becomes `Dead`.
* The last error is stored on the document and shown when the user checks it.

> A failed step is retried after a wait that grows each time. After 5 attempts the document is `Dead`. An empty or unreadable file skips the retries and goes straight to `Dead`.

### 7.3 Asking
* A question searches every `Ready` document, or only the ones the user names.
* The answer is built only from the pieces of the documents most relevant to the question.
* Every answer lists its citations: document, piece number, and page where the file has pages.
* If no piece is relevant enough, the answer is *"I couldn't find this in your documents."* The model never answers from its general knowledge.

### 7.4 Reliability guarantees
*These are product promises. The engineering spec decides how to keep them.*

* Uploading the same file twice, at any time, never processes it twice.
* No document stays stuck. Every document ends `Ready` or `Dead`.
* A crash never loses a document or its progress.
* A slow or failing AI service gives a clear error. It never gives half an answer, and never marks a document `Ready` by mistake.

### 7.5 Access and safety
* Every request needs the API key. Without it, nothing is read or written.
* The AI provider is chosen by configuration and can be swapped without code changes.
* With the default local model, documents and questions never leave the machine.

### 7.6 Messages the user can see
Each case gets its own plain message:
* `Unsupported file type.`
* `File too large.`
* `Document not found.`
* `Document not ready yet.`
* `I couldn't find this in your documents.`
* `AI service unavailable, try again.`
* `Missing or wrong API key.`

## 8. Edge cases

* **Two identical uploads at the same moment:** Exactly one document is created, and both callers get its id.
* **Empty file, or a PDF with no readable text:** Marked `Dead` at once with a clear error, because retrying cannot fix it (decision **D5**).
* **Worker dies mid-job:** Another worker picks the document up after its lease runs out and finishes it.
* **AI service down during processing:** The document waits and retries. If the service comes back before the last attempt, the document still ends `Ready`.
* **Question names only documents that aren't `Ready`:** The user is told they aren't ready yet (decision **D7**).
* **Question when no documents are `Ready` at all:** The same "not ready" message, never an empty or made-up answer.

## 9. Acceptance criteria

*All database checks run against real PostgreSQL with `pgvector`, not an in-memory stand-in.*

### Upload
1. A new file returns an id with status `Uploaded`, and later reaches `Ready`.
2. The same file uploaded twice creates one document.
3. The same file uploaded twice at the same moment creates one document.
4. An unsupported file type is rejected with a clear message.

### Processing
1. Two workers running at once never process the same document.
2. A worker killed halfway: its document is picked up after the lease runs out and reaches `Ready`.
3. A document that keeps failing ends `Dead` after the maximum attempts, with its error stored.

### Asking
1. A known question on a small test document returns an answer citing the expected piece.
2. A question the documents don't cover returns *"I couldn't find this in your documents"* with no citations.
3. A failing AI call returns a clear error and no partial answer.

### For the owner
1. The `README` runs exactly as written, in 3 commands, with a sample upload and question using `curl`.
2. `DECISIONS.md` covers at least: `pgvector` versus a separate vector database, chunk size and overlap, the lease and pickup approach, the similarity threshold, and how AI failures are handled.
3. The owner answers all six of these without notes:
   1. Why `pgvector` instead of a separate vector database?
   2. How was the chunk size picked, and what goes wrong if it's too big or too small?
   3. What happens if the same file is uploaded twice at the same moment?
   4. How does retrieval find the right pieces?
   5. What happens when the AI call fails or times out?
   6. What happens if a worker crashes halfway through a document?

## 10. Milestones

1. **Build (17 to 19 Dec):** Upload and duplicates; the pipeline, workers, and retries; chunking, embeddings, and asking with citations. Every acceptance check passes.
2. **Understand (21 to 30 Dec):** Read the upload path line by line, then one of the six questions per session, then all six out loud. Write the `README` and `DECISIONS.md` in the owner's own words.
3. **Ship (31 Dec to 2 Jan):** Draft the LinkedIn post on 31 Dec. Add DocQA to the resume on 2 Jan, only once all six questions can be answered cold. Post in the first week of January.

> Code written with an AI coding agent counts as done only after the owner can explain it. That is what milestone 2 is for.

## 11. Decisions

### Proposed defaults (confirm or change)
* **D1. AI provider:** Default: Ollama running locally, with `nomic-embed-text` for embeddings (768 dimensions) and a small chat model. It is free, and the provider can be swapped by configuration. This must be settled before building, because the embedding size is fixed in the database schema.
* **D2. Where vectors live:** Default: `pgvector` inside PostgreSQL, not a separate vector database. One database holds documents, pieces, and vectors, so one transaction covers them all, with fewer moving parts at this scale.
* **D3. Chunk size and overlap:** Default: start around 500 tokens with 50 to 100 tokens of overlap, then tune on the test documents. Both are configurable, and the final choice is explained in `DECISIONS.md`.
* **D4. Similarity threshold:** Default: a fixed cutoff, tuned on the test documents. Below it, the answer is *"I couldn't find this in your documents."*
* **D5. Permanent versus temporary failures:** Default: an empty or unreadable file goes straight to `Dead`. AI timeouts and outages are retried, up to 5 attempts.
* **D6. Lease length:** Default: 5 minutes, comfortably longer than a normal job, so a live worker is never mistaken for a dead one.
* **D7. Asking about documents that aren't ready:** Default: only `Ready` documents are searched. If every named document is still processing, the user is told it isn't ready yet.
* **D8. File size limit:** Default: 10 MB per file.
* **D9. Access:** Default: one static API key sent in a request header. Accounts are a later phase.

### Open
* **Chat model:** Which small model runs fast enough on the owner's laptop. Decide on day 1 of the build.
* **Name:** DocQA is a working name.
* **Live demo:** Whether to host it later, so interviewers can try it from a link instead of a local setup.

## 12. Handed to the engineering spec

Covered in `SPEC.md` rather than here:
* Data model and Flyway migrations, including the unique content hash.
* How workers claim documents, leases and pickup, and the retry backoff formula.
* The HNSW index and how similarity is measured.
* Timeout and retry settings around AI calls.
* API endpoints and request and response shapes.
* The test setup with Testcontainers and the `pgvector` image.