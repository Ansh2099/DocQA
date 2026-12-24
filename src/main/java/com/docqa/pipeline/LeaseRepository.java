package com.docqa.pipeline;

import com.docqa.config.DocQaProperties;
import com.docqa.document.DocumentStatus;
import com.docqa.document.FileType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LeaseRepository {

	private final JdbcClient jdbc;
	private final long leaseSeconds;
	private final int maxAttempts;

	public LeaseRepository(JdbcClient jdbc, DocQaProperties properties) {
		this.jdbc = jdbc;
		this.leaseSeconds = properties.worker().leaseDuration().toSeconds();
		this.maxAttempts = properties.worker().maxAttempts();
	}

	public Optional<Claim> claimNext() {
		return jdbc.sql("""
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
						RETURNING d.id, d.attempt_count, d.lease_token
						""")
				.param("newToken", UUID.randomUUID())
				.param("leaseSeconds", leaseSeconds)
				.param("maxAttempts", maxAttempts)
				.query((rs, rowNum) -> new Claim(
						rs.getObject("id", UUID.class),
						rs.getInt("attempt_count"),
						rs.getObject("lease_token", UUID.class)))
				.optional();
	}

	public int sweepExhaustedLeases() {
		return jdbc.sql("""
						UPDATE documents
						SET    status = 'DEAD', last_error = 'Processing stopped responding on the final attempt; lease expired.',
						       lease_token = NULL, lease_expires_at = NULL, updated_at = now()
						WHERE  status IN ('PARSING','CHUNKING','EMBEDDING') AND lease_expires_at < now() AND attempt_count >= :maxAttempts
						""")
				.param("maxAttempts", maxAttempts)
				.update();
	}

	public ClaimedContent loadContent(Claim claim) {
		return jdbc.sql("""
						SELECT file_type, content FROM documents
						WHERE  id = :id AND lease_token = :token AND status = 'PARSING'
						""")
				.param("id", claim.documentId())
				.param("token", claim.leaseToken())
				.query((rs, rowNum) -> new ClaimedContent(FileType.valueOf(rs.getString("file_type")), rs.getBytes("content")))
				.optional()
				.orElseThrow(() -> new LeaseLostException(claim.documentId()));
	}

	public void advance(Claim claim, DocumentStatus from, DocumentStatus to) {
		int updated = jdbc.sql("""
						UPDATE documents
						SET    status = :next, lease_expires_at = now() + make_interval(secs => :leaseSeconds), updated_at = now()
						WHERE  id = :id AND lease_token = :token AND status = :expected
						""")
				.param("next", to.name())
				.param("leaseSeconds", leaseSeconds)
				.param("id", claim.documentId())
				.param("token", claim.leaseToken())
				.param("expected", from.name())
				.update();
		requireOwned(claim, updated);
	}

	public void renew(Claim claim) {
		int updated = jdbc.sql("""
						UPDATE documents
						SET    lease_expires_at = now() + make_interval(secs => :leaseSeconds), updated_at = now()
						WHERE  id = :id AND lease_token = :token
						""")
				.param("leaseSeconds", leaseSeconds)
				.param("id", claim.documentId())
				.param("token", claim.leaseToken())
				.update();
		requireOwned(claim, updated);
	}

	public void markFailed(Claim claim, String error, long delaySeconds) {
		int updated = jdbc.sql("""
						UPDATE documents
						SET    status = 'FAILED', last_error = :error, next_retry_at = now() + make_interval(secs => :delaySeconds),
						       lease_token = NULL, lease_expires_at = NULL, updated_at = now()
						WHERE  id = :id AND lease_token = :token
						""")
				.param("error", error)
				.param("delaySeconds", delaySeconds)
				.param("id", claim.documentId())
				.param("token", claim.leaseToken())
				.update();
		requireOwned(claim, updated);
	}

	public void markDead(Claim claim, String error) {
		int updated = jdbc.sql("""
						UPDATE documents
						SET    status = 'DEAD', last_error = :error, next_retry_at = NULL,
						       lease_token = NULL, lease_expires_at = NULL, updated_at = now()
						WHERE  id = :id AND lease_token = :token
						""")
				.param("error", error)
				.param("id", claim.documentId())
				.param("token", claim.leaseToken())
				.update();
		requireOwned(claim, updated);
	}

	public void markReady(Claim claim) {
		int updated = jdbc.sql("""
						UPDATE documents
						SET    status = 'READY', lease_token = NULL, lease_expires_at = NULL, next_retry_at = NULL, updated_at = now()
						WHERE  id = :id AND lease_token = :token AND status = 'EMBEDDING'
						""")
				.param("id", claim.documentId())
				.param("token", claim.leaseToken())
				.update();
		requireOwned(claim, updated);
	}

	private static void requireOwned(Claim claim, int updated) {
		if (updated == 0) {
			throw new LeaseLostException(claim.documentId());
		}
	}
}
