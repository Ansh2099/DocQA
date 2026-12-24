package com.docqa.ai;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class OpenAiCompatibleClientChatTest {

	@RegisterExtension
	static WireMockExtension wireMock = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@Test
	void sendsSystemAndUserMessagesWithTemperatureZeroAndNoStreaming() {
		stubChat("""
				{"choices": [{"message": {"role": "assistant", "content": "20 days [1]."}, "finish_reason": "stop"}]}
				""");

		client().complete("Use only the sources.", "Question: vacation?");

		wireMock.verify(postRequestedFor(urlEqualTo("/v1/chat/completions")).withRequestBody(equalToJson("""
				{
				  "model": "llama3.2:3b",
				  "messages": [
				    {"role": "system", "content": "Use only the sources."},
				    {"role": "user", "content": "Question: vacation?"}
				  ],
				  "temperature": 0.0,
				  "max_tokens": 256,
				  "stream": false
				}
				""")));
	}

	@Test
	void returnsTheAnswerWhenTheModelFinished() {
		stubChat("""
				{"choices": [{"message": {"role": "assistant", "content": "20 days [1]."}, "finish_reason": "stop"}]}
				""");

		assertThat(client().complete("system", "user")).isEqualTo("20 days [1].");
	}

	@Test
	void anAnswerCutOffByTheTokenLimitIsAFailure() {
		stubChat("""
				{"choices": [{"message": {"role": "assistant", "content": "New employees get"}, "finish_reason": "length"}]}
				""");

		assertThatThrownBy(() -> client().complete("system", "user"))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessage("Chat answer did not finish (finish_reason=length)");
	}

	@Test
	void aMissingFinishReasonIsAFailure() {
		stubChat("""
				{"choices": [{"message": {"role": "assistant", "content": "20 days"}}]}
				""");

		assertThatThrownBy(() -> client().complete("system", "user"))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessage("Chat answer did not finish (finish_reason=null)");
	}

	@Test
	void noChoicesIsAFailure() {
		stubChat("""
				{"choices": []}
				""");

		assertThatThrownBy(() -> client().complete("system", "user"))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessage("Chat call returned no answer");
	}

	@Test
	void missingContentIsAFailure() {
		stubChat("""
				{"choices": [{"message": {"role": "assistant"}, "finish_reason": "stop"}]}
				""");

		assertThatThrownBy(() -> client().complete("system", "user"))
				.isInstanceOf(AiUnavailableException.class)
				.hasMessage("Chat call returned an empty answer");
	}

	private static void stubChat(String body) {
		wireMock.stubFor(post("/v1/chat/completions").willReturn(okJson(body)));
	}

	private static OpenAiCompatibleClient client() {
		return OpenAiCompatibleClient.create(AiTestProperties.ai(wireMock.baseUrl() + "/v1", ""));
	}
}
