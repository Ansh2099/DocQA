package com.docqa.ai;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class OpenAiCompatibleClientEmbeddingTest {

	@RegisterExtension
	static WireMockExtension wireMock = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@Test
	void sendsModelAndInputsWithTheApiKey() {
		wireMock.stubFor(post("/v1/embeddings").willReturn(okJson("""
				{"data": [{"index": 0, "embedding": [0.1, 0.2, 0.3]}, {"index": 1, "embedding": [0.4, 0.5, 0.6]}]}
				""")));

		client("secret").embed(List.of("first", "second"));

		wireMock.verify(postRequestedFor(urlEqualTo("/v1/embeddings"))
				.withHeader("Authorization", equalTo("Bearer secret"))
				.withHeader("Content-Type", equalTo("application/json"))
				.withRequestBody(equalToJson("""
						{"model": "nomic-embed-text", "input": ["first", "second"]}
						""")));
	}

	@Test
	void sendsNoAuthorizationHeaderWithoutAnApiKey() {
		wireMock.stubFor(post("/v1/embeddings").willReturn(okJson("""
				{"data": [{"index": 0, "embedding": [0.1, 0.2, 0.3]}]}
				""")));

		client("").embed(List.of("first"));

		wireMock.verify(postRequestedFor(urlEqualTo("/v1/embeddings")).withHeader("Authorization", absent()));
	}

	@Test
	void returnsVectorsInInputOrderEvenIfTheReplyIsShuffled() {
		wireMock.stubFor(post("/v1/embeddings").willReturn(okJson("""
				{"data": [{"index": 1, "embedding": [0.4, 0.5, 0.6]}, {"index": 0, "embedding": [0.1, 0.2, 0.3]}]}
				""")));

		List<float[]> vectors = client("").embed(List.of("first", "second"));

		assertThat(vectors).hasSize(2);
		assertThat(vectors.get(0)).containsExactly(0.1f, 0.2f, 0.3f);
		assertThat(vectors.get(1)).containsExactly(0.4f, 0.5f, 0.6f);
	}

	@Test
	void emptyInputMakesNoCall() {
		assertThat(client("").embed(List.of())).isEmpty();
		assertThat(wireMock.getAllServeEvents()).isEmpty();
	}

	@Test
	void fewerVectorsThanInputsIsAFailure() {
		wireMock.stubFor(post("/v1/embeddings").willReturn(okJson("""
				{"data": [{"index": 0, "embedding": [0.1, 0.2, 0.3]}]}
				""")));

		assertThatThrownBy(() -> client("").embed(List.of("first", "second")))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessage("Embedding call returned 1 vectors for 2 inputs");
	}

	@Test
	void missingDataIsAFailure() {
		wireMock.stubFor(post("/v1/embeddings").willReturn(okJson("{}")));

		assertThatThrownBy(() -> client("").embed(List.of("first")))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessage("Embedding call returned 0 vectors for 1 inputs");
	}

	@Test
	void wrongVectorSizeIsAFailure() {
		wireMock.stubFor(post("/v1/embeddings").willReturn(okJson("""
				{"data": [{"index": 0, "embedding": [0.1, 0.2]}]}
				""")));

		assertThatThrownBy(() -> client("").embed(List.of("first")))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessage("Embedding has 2 dimensions, expected 3");
	}

	private static OpenAiCompatibleClient client(String apiKey) {
		return OpenAiCompatibleClient.create(AiTestProperties.ai(wireMock.baseUrl() + "/v1", apiKey));
	}
}
