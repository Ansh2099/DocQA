package com.docqa.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.document.DocumentStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ClaimIT extends PipelineIntegrationTest {

	private static final int DOCUMENTS = 50;
	private static final int THREADS = 8;

	@Test
	void concurrentWorkersClaimEveryDocumentExactlyOnce() throws Exception {
		List<UUID> inserted = new ArrayList<>();
		for (int i = 0; i < DOCUMENTS; i++) {
			inserted.add(insertText("Document number " + i));
		}
		Queue<Claim> claims = new ConcurrentLinkedQueue<>();
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(THREADS);
		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int t = 0; t < THREADS; t++) {
				futures.add(pool.submit(() -> {
					start.await();
					for (Optional<Claim> claim = leases.claimNext(); claim.isPresent(); claim = leases.claimNext()) {
						claims.add(claim.get());
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(60, TimeUnit.SECONDS);
			}
		}
		finally {
			pool.shutdownNow();
		}

		assertThat(claims).hasSize(DOCUMENTS);
		assertThat(claims).extracting(Claim::documentId).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(inserted);
		assertThat(claims).extracting(Claim::attempt).containsOnly(1);
		assertThat(jdbc.sql("SELECT count(*) FROM documents WHERE status = 'PARSING' AND attempt_count = 1").query(Long.class).single())
				.isEqualTo(DOCUMENTS);
	}

	@Test
	void claimSetsParsingAttemptAndLease() {
		UUID id = insertText("Vacation policy.");

		Claim claim = claimNext();

		assertThat(claim.documentId()).isEqualTo(id);
		assertThat(claim.attempt()).isEqualTo(1);
		assertThat(status(id)).isEqualTo(DocumentStatus.PARSING);
		assertThat(jdbc.sql("SELECT lease_token FROM documents WHERE id = :id").param("id", id).query(UUID.class).single())
				.isEqualTo(claim.leaseToken());
		assertThat(jdbc.sql("SELECT lease_expires_at > now() + interval '4 minutes' FROM documents WHERE id = :id")
				.param("id", id).query(Boolean.class).single()).isTrue();
	}

	@Test
	void oldestDocumentIsClaimedFirst() {
		UUID first = insertText("First.");
		insertText("Second.");

		assertThat(claimNext().documentId()).isEqualTo(first);
	}

	@Test
	void documentWithALiveLeaseIsNotClaimable() {
		insertText("Vacation policy.");
		claimNext();

		assertThat(leases.claimNext()).isEmpty();
	}

	@Test
	void expiredLeaseIsReclaimedWithANewTokenAndTheNextAttempt() {
		UUID id = insertText("Vacation policy.");
		Claim first = claimNext();
		expireLease(id);

		Claim second = claimNext();

		assertThat(second.documentId()).isEqualTo(id);
		assertThat(second.attempt()).isEqualTo(2);
		assertThat(second.leaseToken()).isNotEqualTo(first.leaseToken());
		assertThat(lastError(id)).isEqualTo("Previous attempt stopped responding; lease expired.");
	}

	@Test
	void failedDocumentIsClaimableOnlyOnceItsRetryIsDue() {
		UUID id = insertText("Vacation policy.");
		leases.markFailed(claimNext(), "AI down", 60);

		assertThat(leases.claimNext()).isEmpty();

		makeRetryDue(id);
		Claim retry = claimNext();

		assertThat(retry.documentId()).isEqualTo(id);
		assertThat(retry.attempt()).isEqualTo(2);
		assertThat(lastError(id)).isEqualTo("AI down");
		assertThat(jdbc.sql("SELECT next_retry_at IS NULL FROM documents WHERE id = :id").param("id", id).query(Boolean.class).single())
				.isTrue();
	}

	@Test
	void expiredLeaseOnTheFinalAttemptIsSweptToDead() {
		UUID id = insertText("Vacation policy.");
		claimNext();
		jdbc.sql("UPDATE documents SET attempt_count = 5, status = 'EMBEDDING' WHERE id = :id").param("id", id).update();
		expireLease(id);

		assertThat(leases.claimNext()).isEmpty();
		assertThat(leases.sweepExhaustedLeases()).isEqualTo(1);

		assertThat(status(id)).isEqualTo(DocumentStatus.DEAD);
		assertThat(lastError(id)).isEqualTo("Processing stopped responding on the final attempt; lease expired.");
		assertThat(jdbc.sql("SELECT lease_token IS NULL AND lease_expires_at IS NULL FROM documents WHERE id = :id")
				.param("id", id).query(Boolean.class).single()).isTrue();
	}

	@Test
	void sweepLeavesLiveLeasesAlone() {
		UUID id = insertText("Vacation policy.");
		claimNext();
		jdbc.sql("UPDATE documents SET attempt_count = 5 WHERE id = :id").param("id", id).update();

		assertThat(leases.sweepExhaustedLeases()).isZero();
		assertThat(status(id)).isEqualTo(DocumentStatus.PARSING);
	}

	@Test
	void terminalDocumentsAreNeverClaimed() {
		UUID ready = insertText("Ready one.");
		UUID dead = insertText("Dead one.");
		jdbc.sql("UPDATE documents SET status = 'READY' WHERE id = :id").param("id", ready).update();
		jdbc.sql("UPDATE documents SET status = 'DEAD' WHERE id = :id").param("id", dead).update();

		assertThat(leases.claimNext()).isEmpty();
	}
}
