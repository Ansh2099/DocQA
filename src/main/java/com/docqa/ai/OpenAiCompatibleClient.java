package com.docqa.ai;

import com.docqa.config.DocQaProperties;
import com.docqa.dto.ai.ChatMessage;
import com.docqa.dto.ai.ChatRequest;
import com.docqa.dto.ai.ChatResponse;
import com.docqa.dto.ai.EmbeddingRequest;
import com.docqa.dto.ai.EmbeddingResponse;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public class OpenAiCompatibleClient implements EmbeddingClient, ChatClient {

	private final RestClient embeddingHttp;
	private final RestClient chatHttp;
	private final DocQaProperties.Ai.Embedding embedding;
	private final DocQaProperties.Ai.Chat chat;

	OpenAiCompatibleClient(RestClient embeddingHttp, RestClient chatHttp, DocQaProperties.Ai ai) {
		this.embeddingHttp = embeddingHttp;
		this.chatHttp = chatHttp;
		this.embedding = ai.embedding();
		this.chat = ai.chat();
	}

	public static OpenAiCompatibleClient create(DocQaProperties.Ai ai) {
		HttpClient httpClient = HttpClient.newBuilder()
				.connectTimeout(ai.connectTimeout())
				.version(HttpClient.Version.HTTP_1_1)
				.build();
		return new OpenAiCompatibleClient(
				restClient(ai, httpClient, ai.embedding().readTimeout()),
				restClient(ai, httpClient, ai.chat().readTimeout()),
				ai);
	}

	@Override
	public List<float[]> embed(List<String> inputs) {
		if (inputs.isEmpty()) {
			return List.of();
		}
		EmbeddingResponse response = call("Embedding", () -> embeddingHttp.post()
				.uri("/embeddings")
				.contentType(MediaType.APPLICATION_JSON)
				.body(new EmbeddingRequest(embedding.model(), inputs))
				.retrieve()
				.body(EmbeddingResponse.class));

		int received = response == null || response.data() == null ? 0 : response.data().size();
		if (received != inputs.size()) {
			throw new AiUnavailableException("Embedding call returned " + received + " vectors for " + inputs.size() + " inputs");
		}
		List<float[]> vectors = response.data().stream()
				.sorted(Comparator.comparingInt(EmbeddingResponse.Item::index))
				.map(EmbeddingResponse.Item::embedding)
				.toList();
		for (float[] vector : vectors) {
			int dimensions = vector == null ? 0 : vector.length;
			if (dimensions != embedding.dimensions()) {
				throw new AiUnavailableException("Embedding has " + dimensions + " dimensions, expected " + embedding.dimensions());
			}
		}
		return vectors;
	}

	@Override
	public String complete(String systemMessage, String userMessage) {
		ChatRequest request = new ChatRequest(
				chat.model(),
				List.of(new ChatMessage("system", systemMessage), new ChatMessage("user", userMessage)),
				0.0,
				chat.maxTokens(),
				false);
		ChatResponse response = call("Chat", () -> chatHttp.post()
				.uri("/chat/completions")
				.contentType(MediaType.APPLICATION_JSON)
				.body(request)
				.retrieve()
				.body(ChatResponse.class));

		if (response == null || response.choices() == null || response.choices().isEmpty()) {
			throw new AiUnavailableException("Chat call returned no answer");
		}
		ChatResponse.Choice choice = response.choices().getFirst();
		if (!"stop".equals(choice.finishReason())) {
			throw new AiUnavailableException("Chat answer did not finish (finish_reason=" + choice.finishReason() + ")");
		}
		if (choice.message() == null || choice.message().content() == null) {
			throw new AiUnavailableException("Chat call returned an empty answer");
		}
		return choice.message().content();
	}

	private static <T> T call(String name, Supplier<T> request) {
		try {
			return request.get();
		}
		catch (RestClientException e) {
			throw new AiUnavailableException(name + " call failed: " + e.getMessage(), e);
		}
	}

	private static RestClient restClient(DocQaProperties.Ai ai, HttpClient httpClient, Duration readTimeout) {
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(readTimeout);
		RestClient.Builder builder = RestClient.builder()
				.baseUrl(ai.baseUrl())
				.requestFactory(requestFactory);
		if (StringUtils.hasText(ai.apiKey())) {
			builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + ai.apiKey());
		}
		return builder.build();
	}
}
