package com.docqa.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.docqa.document.DocumentStatus;
import com.docqa.pipeline.parse.PdfFixtures;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class PipelineIT extends PipelineIntegrationTest {

	@Test
	void uploadedMarkdownBecomesReadyWithChunks() {
		UUID id = uploadText("handbook.md", "# Handbook\n\nNew employees get 20 vacation days per year.\n\nSick leave is 10 days.");

		worker.pollOnce();

		awaitStatus(id, "Ready");
		HttpResult document = send(HttpMethod.GET, "/documents/" + id, API_KEY);
		assertThat(document.json().get("chunkCount").asInt()).isEqualTo(1);
		assertThat(document.json().get("attemptCount").asInt()).isEqualTo(1);
		assertThat(document.json().get("lastError").isNull()).isTrue();
		assertThat(jdbc.sql("SELECT content FROM document_chunks WHERE document_id = :id").param("id", id).query(String.class).single())
				.isEqualTo("# Handbook\n\nNew employees get 20 vacation days per year.\n\nSick leave is 10 days.");
		assertThat(jdbc.sql("SELECT vector_dims(embedding) FROM document_chunks WHERE document_id = :id").param("id", id)
				.query(Integer.class).single()).isEqualTo(768);
		assertThat(jdbc.sql("SELECT lease_token IS NULL AND lease_expires_at IS NULL AND next_retry_at IS NULL FROM documents WHERE id = :id")
				.param("id", id).query(Boolean.class).single()).isTrue();
	}

	@Test
	void chunksAreEmbeddedWithTheDocumentPrefix() {
		uploadText("handbook.txt", "Vacation policy.");

		processNext();

		assertThat(embeddings.calls()).containsExactly(List.of("search_document: Vacation policy."));
	}

	@Test
	void pdfChunksRecordTheirPages() {
		UUID id = uploadBytes("handbook.pdf", PdfFixtures.pdf("Vacation is 20 days.", "Sick leave is 10 days."));

		processNext();

		assertThat(status(id)).isEqualTo(DocumentStatus.READY);
		Map<String, Object> chunk = jdbc.sql("SELECT page_start, page_end FROM document_chunks WHERE document_id = :id")
				.param("id", id).query().singleRow();
		assertThat(chunk).containsEntry("page_start", 1).containsEntry("page_end", 2);
	}

	@Test
	void largeDocumentIsEmbeddedInBatches() {
		String paragraph = IntStream.range(0, 60).mapToObj(i -> "Rule " + i + " applies to every team.").collect(Collectors.joining(" "));
		String text = IntStream.range(0, 40).mapToObj(i -> "Section " + i + ". " + paragraph).collect(Collectors.joining("\n\n"));
		UUID id = uploadText("big.txt", text);

		processNext();

		assertThat(status(id)).isEqualTo(DocumentStatus.READY);
		long chunks = chunkCount(id);
		assertThat(chunks).isGreaterThan(32);
		assertThat(embeddings.calls()).hasSize((int) Math.ceil(chunks / 32.0));
		assertThat(embeddings.calls()).allSatisfy(call -> assertThat(call).hasSizeLessThanOrEqualTo(32));
		assertThat(jdbc.sql("SELECT chunk_index FROM document_chunks WHERE document_id = :id ORDER BY chunk_index")
				.param("id", id).query(Integer.class).list())
				.containsExactlyElementsOf(IntStream.range(0, (int) chunks).boxed().toList());
		assertThat(jdbc.sql("SELECT max(token_count) FROM document_chunks WHERE document_id = :id").param("id", id)
				.query(Integer.class).single()).isLessThanOrEqualTo(120);
	}

	@Test
	void workerProcessesSeveralDocuments() {
		List<UUID> ids = IntStream.range(0, 4).mapToObj(i -> uploadText("doc" + i + ".txt", "Policy number " + i + ".")).toList();

		await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
			worker.pollOnce();
			assertThat(ids).allSatisfy(id -> assertThat(status(id)).isEqualTo(DocumentStatus.READY));
		});
	}

	private void awaitStatus(UUID id, String status) {
		await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
				.until(() -> send(HttpMethod.GET, "/documents/" + id, API_KEY).field("status").equals(status));
	}
}
