package com.docqa;

import com.docqa.ai.FakeChatClient;
import com.docqa.ai.FakeEmbeddingClient;
import com.docqa.security.ApiKeyFilter;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Import({TestcontainersConfiguration.class, FakeAiClients.class})
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {"docqa.api-key=" + IntegrationTest.API_KEY, "docqa.worker.enabled=false"})
public abstract class IntegrationTest {

	protected static final String API_KEY = "test-key";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Value("${local.server.port}")
	private int port;

	@Autowired
	protected JdbcClient jdbc;

	@Autowired
	private ObjectProvider<FakeEmbeddingClient> fakeEmbeddings;

	@Autowired
	private ObjectProvider<FakeChatClient> fakeChat;

	protected FakeEmbeddingClient embeddings;

	protected FakeChatClient chat;

	protected RestClient http;

	@BeforeEach
	void resetDatabaseAndClient() {
		jdbc.sql("TRUNCATE documents CASCADE").update();
		embeddings = fakeEmbeddings.getIfAvailable();
		chat = fakeChat.getIfAvailable();
		if (embeddings != null) {
			embeddings.reset();
		}
		if (chat != null) {
			chat.reset();
		}
		http = RestClient.builder().baseUrl("http://localhost:" + port).build();
	}

	protected HttpResult upload(String filename, byte[] content) {
		return upload(filename, content, API_KEY);
	}

	protected HttpResult upload(String filename, byte[] content, String apiKey) {
		MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
		parts.add("file", new ByteArrayResource(content) {
			@Override
			public String getFilename() {
				return filename;
			}
		});
		return http.post()
				.uri("/documents")
				.headers(headers -> setApiKey(headers, apiKey))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(parts)
				.exchange((request, response) -> new HttpResult(
						response.getStatusCode().value(), readBody(response.getBody().readAllBytes()), response.getHeaders()));
	}

	protected HttpResult postJson(String path, String json) {
		return http.post()
				.uri(path)
				.headers(headers -> setApiKey(headers, API_KEY))
				.contentType(MediaType.APPLICATION_JSON)
				.body(json)
				.exchange((request, response) -> new HttpResult(
						response.getStatusCode().value(), readBody(response.getBody().readAllBytes()), response.getHeaders()));
	}

	protected HttpResult send(HttpMethod method, String path, String apiKey) {
		return http.method(method)
				.uri(path)
				.headers(headers -> setApiKey(headers, apiKey))
				.exchange((request, response) -> new HttpResult(
						response.getStatusCode().value(), readBody(response.getBody().readAllBytes()), response.getHeaders()));
	}

	protected long documentCount() {
		return jdbc.sql("SELECT count(*) FROM documents").query(Long.class).single();
	}

	private static void setApiKey(HttpHeaders headers, String apiKey) {
		if (apiKey != null) {
			headers.set(ApiKeyFilter.HEADER, apiKey);
		}
	}

	private static String readBody(byte[] body) {
		return new String(body, StandardCharsets.UTF_8);
	}

	protected record HttpResult(int status, String body, HttpHeaders headers) {

		public JsonNode json() {
			return JSON.readTree(body);
		}

		public String field(String name) {
			return json().get(name).asString();
		}
	}

	protected static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}
}
