package com.docqa.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.ai.FakeEmbeddingClient;
import com.docqa.document.DocumentStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RetryIT extends PipelineIntegrationTest {

	@Test
	void documentThatAlwaysFailsIsDeadAfterFiveAttempts() {
		embeddings.failAlways();
		UUID id = uploadText("handbook.txt", "Vacation policy.");
		List<DocumentStatus> statuses = new ArrayList<>();

		for (int attempt = 1; attempt <= 5; attempt++) {
			makeRetryDue(id);
			processNext();
			statuses.add(status(id));
			assertThat(chunkCount(id)).isZero();
		}

		assertThat(statuses).containsExactly(
				DocumentStatus.FAILED, DocumentStatus.FAILED, DocumentStatus.FAILED, DocumentStatus.FAILED, DocumentStatus.DEAD);
		assertThat(attempts(id)).isEqualTo(5);
		assertThat(lastError(id)).isEqualTo(FakeEmbeddingClient.FAILURE);
		makeRetryDue(id);
		assertThat(leases.claimNext()).isEmpty();
	}

	@Test
	void failedDocumentWaitsTheBackoffBeforeRetrying() {
		embeddings.failAlways();
		UUID id = uploadText("handbook.txt", "Vacation policy.");

		processNext();

		assertThat(status(id)).isEqualTo(DocumentStatus.FAILED);
		assertThat(jdbc.sql("SELECT extract(epoch FROM next_retry_at - updated_at)::int FROM documents WHERE id = :id")
				.param("id", id).query(Integer.class).single()).isEqualTo(30);
		assertThat(jdbc.sql("SELECT lease_token IS NULL AND lease_expires_at IS NULL FROM documents WHERE id = :id")
				.param("id", id).query(Boolean.class).single()).isTrue();
		assertThat(leases.claimNext()).isEmpty();

		makeRetryDue(id);
		processNext();

		assertThat(jdbc.sql("SELECT extract(epoch FROM next_retry_at - updated_at)::int FROM documents WHERE id = :id")
				.param("id", id).query(Integer.class).single()).isEqualTo(60);
	}

	@Test
	void documentRecoversWhenTheAiComesBack() {
		embeddings.failNext(2);
		UUID id = uploadText("handbook.txt", "Vacation policy.");

		for (int attempt = 1; attempt <= 3; attempt++) {
			makeRetryDue(id);
			processNext();
		}

		assertThat(status(id)).isEqualTo(DocumentStatus.READY);
		assertThat(attempts(id)).isEqualTo(3);
		assertThat(chunkCount(id)).isEqualTo(1);
		assertThat(lastError(id)).isEqualTo(FakeEmbeddingClient.FAILURE);
	}

	@Test
	void failureMessageIsCutToAThousandCharacters() {
		embeddings.failAlwaysWith("x".repeat(5000));
		UUID id = uploadText("handbook.txt", "Vacation policy.");

		processNext();

		assertThat(lastError(id)).isEqualTo("x".repeat(1000));
	}
}
