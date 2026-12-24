package com.docqa.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.IntegrationTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;

class AuthIT extends IntegrationTest {

	private static final String UNAUTHORIZED = "{\"error\":\"Missing or wrong API key.\"}";

	@ParameterizedTest
	@CsvSource({
			"POST, /documents",
			"GET, /documents/6f1c2a4e-0000-4000-8000-000000000000",
			"POST, /ask",
			"GET, /"
	})
	void everyPathRequiresTheKey(String method, String path) {
		HttpResult result = send(HttpMethod.valueOf(method), path, null);

		assertThat(result.status()).isEqualTo(401);
		assertThat(result.body()).isEqualTo(UNAUTHORIZED);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"", "wrong-key", "TEST-KEY"})
	void uploadWithMissingOrWrongKeyWritesNothing(String apiKey) {
		HttpResult result = upload("handbook.txt", bytes("secret"), apiKey);

		assertThat(result.status()).isEqualTo(401);
		assertThat(result.body()).isEqualTo(UNAUTHORIZED);
		assertThat(documentCount()).isZero();
	}

	@ParameterizedTest
	@ValueSource(strings = {"wrong-key", ""})
	void wrongKeyCannotReadDocuments(String apiKey) {
		String id = upload("handbook.txt", bytes("secret")).field("id");

		assertThat(send(HttpMethod.GET, "/documents/" + id, apiKey).status()).isEqualTo(401);
	}

	@ParameterizedTest
	@ValueSource(strings = {"POST", "GET"})
	void correctKeyIsLetThrough(String method) {
		int status = send(HttpMethod.valueOf(method), "/documents", API_KEY).status();

		assertThat(status).isNotEqualTo(401);
	}
}
