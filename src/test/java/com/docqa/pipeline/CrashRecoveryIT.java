package com.docqa.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.docqa.document.DocumentStatus;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class CrashRecoveryIT extends PipelineIntegrationTest {

	@Autowired
	private ChunkRepository chunks;

	@Autowired
	private TransactionTemplate transaction;

	@Test
	void documentLeftMidwayByADeadWorkerIsRecovered() {
		UUID id = uploadText("handbook.txt", "New employees get 20 vacation days per year.");
		Claim dead = claimNext();
		leases.advance(dead, DocumentStatus.PARSING, DocumentStatus.CHUNKING);
		leases.advance(dead, DocumentStatus.CHUNKING, DocumentStatus.EMBEDDING);
		expireLease(id);

		worker.pollOnce();

		await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
				.until(() -> status(id) == DocumentStatus.READY);
		assertThat(attempts(id)).isEqualTo(2);
		assertThat(lastError(id)).isEqualTo("Previous attempt stopped responding; lease expired.");
		assertThat(chunkCount(id)).isEqualTo(1);
	}

	@Test
	void lateWorkerWritesNothingAfterItsLeaseWasTaken() {
		UUID id = uploadText("handbook.txt", "New employees get 20 vacation days per year.");
		Claim late = claimNext();
		leases.advance(late, DocumentStatus.PARSING, DocumentStatus.CHUNKING);
		leases.advance(late, DocumentStatus.CHUNKING, DocumentStatus.EMBEDDING);
		expireLease(id);
		Claim current = claimNext();

		assertThatThrownBy(() -> transaction.executeWithoutResult(tx -> {
			leases.markReady(late);
			chunks.replaceChunks(id, List.of());
		})).isInstanceOf(LeaseLostException.class);
		assertThatThrownBy(() -> leases.advance(late, DocumentStatus.PARSING, DocumentStatus.CHUNKING)).isInstanceOf(LeaseLostException.class);
		assertThatThrownBy(() -> leases.renew(late)).isInstanceOf(LeaseLostException.class);
		assertThatThrownBy(() -> leases.markFailed(late, "late", 30)).isInstanceOf(LeaseLostException.class);
		assertThatThrownBy(() -> leases.markDead(late, "late")).isInstanceOf(LeaseLostException.class);
		processor.process(late, "late-worker");

		assertThat(status(id)).isEqualTo(DocumentStatus.PARSING);
		assertThat(chunkCount(id)).isZero();

		processor.process(current, TEST_WORKER);

		assertThat(status(id)).isEqualTo(DocumentStatus.READY);
		assertThat(attempts(id)).isEqualTo(2);
		assertThat(chunkCount(id)).isEqualTo(1);
	}

	@Test
	void finishingTwiceKeepsOneSetOfChunks() {
		UUID id = uploadText("handbook.txt", "New employees get 20 vacation days per year.");
		processNext();
		jdbc.sql("UPDATE documents SET status = 'FAILED', next_retry_at = now() - interval '1 second' WHERE id = :id").param("id", id).update();

		processNext();

		assertThat(status(id)).isEqualTo(DocumentStatus.READY);
		assertThat(chunkCount(id)).isEqualTo(1);
	}

	@Test
	void advanceFromTheWrongStatusIsTreatedAsLeaseLost() {
		uploadText("handbook.txt", "Vacation policy.");
		Claim claim = claimNext();

		assertThatThrownBy(() -> leases.advance(claim, DocumentStatus.CHUNKING, DocumentStatus.EMBEDDING))
				.isInstanceOf(LeaseLostException.class);
	}
}
