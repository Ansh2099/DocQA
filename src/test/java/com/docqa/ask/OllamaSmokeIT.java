package com.docqa.ask;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.document.DocumentStatus;
import com.docqa.pipeline.PipelineIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@Tag("ollama")
@TestPropertySource(properties = "docqa.test.fake-ai=false")
class OllamaSmokeIT extends PipelineIntegrationTest {

	private UUID handbook;
	private UUID travelPolicy;

	@BeforeEach
	void processSamples() throws IOException {
		handbook = uploadBytes("handbook.md", Files.readAllBytes(Path.of("samples/handbook.md")));
		travelPolicy = uploadBytes("travel-policy.pdf", Files.readAllBytes(Path.of("samples/travel-policy.pdf")));
		processNext();
		processNext();
		assertThat(status(handbook)).isEqualTo(DocumentStatus.READY);
		assertThat(status(travelPolicy)).isEqualTo(DocumentStatus.READY);
	}

	@Test
	void answersFromTheHandbookWithACitation() {
		HttpResult result = postJson("/ask", "{\"question\":\"How many vacation days do full-time employees get?\"}");

		assertThat(result.status()).isEqualTo(200);
		assertThat(result.field("answer")).contains("20");
		JsonNode citation = result.json().get("citations").get(0);
		assertThat(citation.get("documentId").asString()).isEqualTo(handbook.toString());
	}

	@Test
	void answersFromThePdfWithItsPage() {
		HttpResult result = postJson("/ask", "{\"question\":\"What is the hotel limit per night in Paris?\"}");

		assertThat(result.field("answer")).contains("220");
		JsonNode citation = result.json().get("citations").get(0);
		assertThat(citation.get("documentId").asString()).isEqualTo(travelPolicy.toString());
		assertThat(citation.get("pageStart").asInt()).isEqualTo(2);
	}

	@Test
	void unrelatedQuestionIsNotFound() {
		HttpResult result = postJson("/ask", "{\"question\":\"What is the capital of France?\"}");

		assertThat(result.field("answer")).isEqualTo("I couldn't find this in your documents.");
		assertThat(result.json().get("citations")).isEmpty();
	}

	@Test
	void relatedButUncoveredQuestionIsNotFound() {
		HttpResult result = postJson("/ask", "{\"question\":\"What is the company's parental leave policy?\"}");

		assertThat(result.field("answer")).isEqualTo("I couldn't find this in your documents.");
	}
}
