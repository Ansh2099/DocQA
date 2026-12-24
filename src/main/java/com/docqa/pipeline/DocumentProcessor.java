package com.docqa.pipeline;

import com.docqa.ai.EmbeddingClient;
import com.docqa.config.DocQaProperties;
import com.docqa.document.DocumentStatus;
import com.docqa.pipeline.chunk.Chunk;
import com.docqa.pipeline.chunk.Chunker;
import com.docqa.pipeline.parse.DocumentParser;
import com.docqa.pipeline.parse.PageText;
import com.docqa.pipeline.parse.PermanentProcessingException;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class DocumentProcessor {

	private static final Logger log = LoggerFactory.getLogger(DocumentProcessor.class);
	private static final int MAX_ERROR_LENGTH = 1000;

	private final LeaseRepository leases;
	private final ChunkRepository chunks;
	private final DocumentParser parser;
	private final Chunker chunker;
	private final EmbeddingClient embeddings;
	private final Backoff backoff;
	private final TransactionTemplate transaction;
	private final int batchSize;
	private final String documentPrefix;
	private final int maxAttempts;

	public DocumentProcessor(LeaseRepository leases, ChunkRepository chunks, DocumentParser parser, Chunker chunker,
			EmbeddingClient embeddings, Backoff backoff, TransactionTemplate transaction, DocQaProperties properties) {
		this.leases = leases;
		this.chunks = chunks;
		this.parser = parser;
		this.chunker = chunker;
		this.embeddings = embeddings;
		this.backoff = backoff;
		this.transaction = transaction;
		this.batchSize = properties.ai().embedding().batchSize();
		this.documentPrefix = properties.ai().embedding().documentPrefix();
		this.maxAttempts = properties.worker().maxAttempts();
	}

	public void process(Claim claim, String workerId) {
		try {
			run(claim, workerId);
		}
		catch (LeaseLostException e) {
			log.warn("documentId={} attempt={} workerId={} lease lost, dropping job", claim.documentId(), claim.attempt(), workerId);
		}
		catch (PermanentProcessingException e) {
			log.warn("documentId={} attempt={} workerId={} permanent failure: {}", claim.documentId(), claim.attempt(), workerId, e.getMessage());
			record(claim, workerId, () -> leases.markDead(claim, errorText(e)));
		}
		catch (RuntimeException e) {
			if (claim.attempt() >= maxAttempts) {
				log.error("documentId={} attempt={} workerId={} failed on the final attempt", claim.documentId(), claim.attempt(), workerId, e);
				record(claim, workerId, () -> leases.markDead(claim, errorText(e)));
			}
			else {
				long delay = backoff.delaySeconds(claim.attempt());
				log.error("documentId={} attempt={} workerId={} failed, retrying in {}s", claim.documentId(), claim.attempt(), workerId, delay, e);
				record(claim, workerId, () -> leases.markFailed(claim, errorText(e), delay));
			}
		}
	}

	private void run(Claim claim, String workerId) {
		ClaimedContent content = leases.loadContent(claim);
		List<PageText> pages = parser.parse(content.fileType(), content.content());
		log.info("documentId={} attempt={} workerId={} parsed {} pages", claim.documentId(), claim.attempt(), workerId, pages.size());
		leases.advance(claim, DocumentStatus.PARSING, DocumentStatus.CHUNKING);

		List<Chunk> pieces = chunker.chunk(pages);
		log.info("documentId={} attempt={} workerId={} made {} chunks", claim.documentId(), claim.attempt(), workerId, pieces.size());
		leases.advance(claim, DocumentStatus.CHUNKING, DocumentStatus.EMBEDDING);

		List<EmbeddedChunk> embedded = embed(claim, pieces);
		log.info("documentId={} attempt={} workerId={} embedded {} chunks", claim.documentId(), claim.attempt(), workerId, embedded.size());

		transaction.executeWithoutResult(status -> {
			leases.markReady(claim);
			chunks.replaceChunks(claim.documentId(), embedded);
		});
		log.info("documentId={} attempt={} workerId={} ready", claim.documentId(), claim.attempt(), workerId);
	}

	private List<EmbeddedChunk> embed(Claim claim, List<Chunk> pieces) {
		List<EmbeddedChunk> embedded = new ArrayList<>(pieces.size());
		for (int start = 0; start < pieces.size(); start += batchSize) {
			List<Chunk> batch = pieces.subList(start, Math.min(start + batchSize, pieces.size()));
			List<float[]> vectors = embeddings.embed(batch.stream().map(chunk -> documentPrefix + chunk.content()).toList());
			for (int i = 0; i < batch.size(); i++) {
				embedded.add(new EmbeddedChunk(batch.get(i), vectors.get(i)));
			}
			leases.renew(claim);
		}
		return embedded;
	}

	private static void record(Claim claim, String workerId, Runnable write) {
		try {
			write.run();
		}
		catch (LeaseLostException e) {
			log.warn("documentId={} attempt={} workerId={} lease lost before the failure was recorded", claim.documentId(), claim.attempt(), workerId);
		}
		catch (RuntimeException e) {
			log.error("documentId={} attempt={} workerId={} could not record the failure; the lease will expire", claim.documentId(), claim.attempt(), workerId, e);
		}
	}

	private static String errorText(RuntimeException e) {
		String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH);
	}
}
