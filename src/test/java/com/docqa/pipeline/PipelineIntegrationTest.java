package com.docqa.pipeline;

import com.docqa.IntegrationTest;
import com.docqa.document.ContentHasher;
import com.docqa.document.DocumentStatus;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class PipelineIntegrationTest extends IntegrationTest {

	protected static final String TEST_WORKER = "test-worker";

	@Autowired
	protected LeaseRepository leases;

	@Autowired
	protected DocumentProcessor processor;

	@Autowired
	protected DocumentWorker worker;

	protected UUID uploadText(String filename, String text) {
		return uploadBytes(filename, bytes(text));
	}

	protected UUID uploadBytes(String filename, byte[] content) {
		return UUID.fromString(upload(filename, content).field("id"));
	}

	protected UUID insertText(String text) {
		byte[] content = bytes(text);
		return jdbc.sql("""
						INSERT INTO documents (filename, file_type, size_bytes, content_hash, content)
						VALUES ('doc.txt', 'TEXT', :size, :hash, :content)
						RETURNING id
						""")
				.param("size", content.length)
				.param("hash", ContentHasher.sha256Hex(content))
				.param("content", content)
				.query(UUID.class)
				.single();
	}

	protected Claim claimNext() {
		return leases.claimNext().orElseThrow();
	}

	protected Claim processNext() {
		Claim claim = claimNext();
		processor.process(claim, TEST_WORKER);
		return claim;
	}

	protected DocumentStatus status(UUID id) {
		return DocumentStatus.valueOf(column(id, "status"));
	}

	protected int attempts(UUID id) {
		return Integer.parseInt(column(id, "attempt_count"));
	}

	protected String lastError(UUID id) {
		return column(id, "last_error");
	}

	protected long chunkCount(UUID id) {
		return jdbc.sql("SELECT count(*) FROM document_chunks WHERE document_id = :id").param("id", id).query(Long.class).single();
	}

	protected void expireLease(UUID id) {
		jdbc.sql("UPDATE documents SET lease_expires_at = now() - interval '1 second' WHERE id = :id").param("id", id).update();
	}

	protected void makeRetryDue(UUID id) {
		jdbc.sql("UPDATE documents SET next_retry_at = now() - interval '1 second' WHERE id = :id AND next_retry_at IS NOT NULL")
				.param("id", id)
				.update();
	}

	private String column(UUID id, String column) {
		return jdbc.sql("SELECT " + column + "::text FROM documents WHERE id = :id").param("id", id).query(String.class).single();
	}
}
