package com.docqa.ai;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class OpenAiCompatibleClientFailureTest {

	@RegisterExtension
	static WireMockExtension wireMock = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	static Stream<Arguments> calls() {
		Consumer<OpenAiCompatibleClient> embed = client -> client.embed(List.of("text"));
		Consumer<OpenAiCompatibleClient> chat = client -> client.complete("system", "user");
		return Stream.of(Arguments.of("embedding", embed), Arguments.of("chat", chat));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("calls")
	void serverErrorIsAFailure(String name, Consumer<OpenAiCompatibleClient> call) {
		assertFailsWith(aResponse().withStatus(500).withBody("boom"), call);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("calls")
	void modelNotFoundIsAFailure(String name, Consumer<OpenAiCompatibleClient> call) {
		assertFailsWith(aResponse().withStatus(404).withBody("{\"error\":{\"message\":\"model not found\"}}"), call);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("calls")
	void rateLimitIsAFailure(String name, Consumer<OpenAiCompatibleClient> call) {
		assertFailsWith(aResponse().withStatus(429), call);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("calls")
	void slowReplyTimesOutInsteadOfHanging(String name, Consumer<OpenAiCompatibleClient> call) {
		wireMock.stubFor(post(anyUrl()).willReturn(okJson("{}").withFixedDelay(5_000)));
		OpenAiCompatibleClient client = OpenAiCompatibleClient.create(AiTestProperties.ai(wireMock.baseUrl() + "/v1", ""));
		long start = System.nanoTime();

		assertThatThrownBy(() -> call.accept(client))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessageContaining("call failed");

		assertThat(Duration.ofNanos(System.nanoTime() - start))
				.isGreaterThanOrEqualTo(AiTestProperties.READ_TIMEOUT)
				.isLessThan(Duration.ofSeconds(3));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("calls")
	void connectionResetIsAFailure(String name, Consumer<OpenAiCompatibleClient> call) {
		assertFailsWith(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER), call);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("calls")
	void emptyReplyIsAFailure(String name, Consumer<OpenAiCompatibleClient> call) {
		assertFailsWith(aResponse().withFault(Fault.EMPTY_RESPONSE), call);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("calls")
	void unreadableBodyIsAFailure(String name, Consumer<OpenAiCompatibleClient> call) {
		assertFailsWith(okJson("this is not json"), call);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("calls")
	void unreachableServiceIsAFailure(String name, Consumer<OpenAiCompatibleClient> call) throws IOException {
		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		OpenAiCompatibleClient client = OpenAiCompatibleClient.create(AiTestProperties.ai("http://localhost:" + closedPort + "/v1", ""));

		assertThatThrownBy(() -> call.accept(client))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessageContaining("call failed");
	}

	private static void assertFailsWith(ResponseDefinitionBuilder response, Consumer<OpenAiCompatibleClient> call) {
		wireMock.stubFor(post(anyUrl()).willReturn(response));
		OpenAiCompatibleClient client = OpenAiCompatibleClient.create(AiTestProperties.ai(wireMock.baseUrl() + "/v1", ""));

		assertThatThrownBy(() -> call.accept(client))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessageContaining("call failed");
	}
}
