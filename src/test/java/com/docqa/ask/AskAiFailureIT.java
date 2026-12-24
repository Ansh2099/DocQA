package com.docqa.ask;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.IntegrationTest;
import com.docqa.document.ContentHasher;
import com.docqa.pipeline.ChunkRepository;
import com.docqa.pipeline.EmbeddedChunk;
import com.docqa.pipeline.chunk.Chunk;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"docqa.test.fake-ai=false", "docqa.ai.chat.read-timeout=1s"})
class AskAiFailureIT extends IntegrationTest {

	private static final String UNAVAILABLE = "{\"error\":\"AI service unavailable, try again.\"}";
	private static final String QUESTION = "{\"question\":\"How many vacation days?\"}";

	@RegisterExtension
	static WireMockExtension wireMock = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@DynamicPropertySource
	static void aiBaseUrl(DynamicPropertyRegistry registry) {
		registry.add("docqa.ai.base-url", () -> wireMock.baseUrl() + "/v1");
	}

	@Autowired
	private ChunkRepository chunks;

	private final float[] vector = unitVector();

	@BeforeEach
	void readyDocumentWithOneChunk() {
		byte[] content = bytes("Vacation is 20 days.");
		UUID id = jdbc.sql("""
						INSERT INTO documents (filename, file_type, size_bytes, content_hash, content, status, attempt_count)
						VALUES ('handbook.txt', 'TEXT', :size, :hash, :content, 'READY', 1)
						RETURNING id
						""")
				.param("size", content.length)
				.param("hash", ContentHasher.sha256Hex(content))
				.param("content", content)
				.query(UUID.class)
				.single();
		chunks.replaceChunks(id, List.of(new EmbeddedChunk(new Chunk(0, "Vacation is 20 days.", 6, null, null), vector)));
		wireMock.stubFor(post(urlEqualTo("/v1/embeddings")).willReturn(okJson(embeddingReply())));
	}

	@Test
	void workingAiGivesACitedAnswer() {
		wireMock.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(okJson(chatReply("Vacation is 20 days [1].", "stop"))));

		HttpResult result = postJson("/ask", QUESTION);

		assertThat(result.status()).isEqualTo(200);
		assertThat(result.field("answer")).isEqualTo("Vacation is 20 days [1].");
	}

	@Test
	void embeddingServerErrorIsUnavailable() {
		wireMock.stubFor(post(urlEqualTo("/v1/embeddings")).willReturn(aResponse().withStatus(500).withBody("boom")));

		assertUnavailable(postJson("/ask", QUESTION));
	}

	@Test
	void slowChatReplyIsUnavailable() {
		wireMock.stubFor(post(urlEqualTo("/v1/chat/completions"))
				.willReturn(okJson(chatReply("Vacation is 20 days [1].", "stop")).withFixedDelay(3_000)));

		assertUnavailable(postJson("/ask", QUESTION));
	}

	@Test
	void connectionResetIsUnavailable() {
		wireMock.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

		assertUnavailable(postJson("/ask", QUESTION));
	}

	@Test
	void cutOffAnswerIsUnavailable() {
		wireMock.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(okJson(chatReply("Vacation is 20 da", "length"))));

		assertUnavailable(postJson("/ask", QUESTION));
	}

	private static void assertUnavailable(HttpResult result) {
		assertThat(result.status()).isEqualTo(503);
		assertThat(result.body()).isEqualTo(UNAVAILABLE);
	}

	private String embeddingReply() {
		String numbers = IntStream.range(0, vector.length).mapToObj(i -> Float.toString(vector[i])).collect(Collectors.joining(","));
		return "{\"data\":[{\"index\":0,\"embedding\":[" + numbers + "]}]}";
	}

	private static String chatReply(String content, String finishReason) {
		return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\"},\"finish_reason\":\"" + finishReason + "\"}]}";
	}

	private static float[] unitVector() {
		float[] vector = new float[768];
		Arrays.fill(vector, (float) (1 / Math.sqrt(768)));
		return vector;
	}
}
