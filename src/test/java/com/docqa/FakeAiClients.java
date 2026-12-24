package com.docqa;

import com.docqa.ai.FakeChatClient;
import com.docqa.ai.FakeEmbeddingClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "docqa.test.fake-ai", havingValue = "true", matchIfMissing = true)
class FakeAiClients {

	@Bean
	@Primary
	FakeEmbeddingClient fakeEmbeddingClient() {
		return new FakeEmbeddingClient();
	}

	@Bean
	@Primary
	FakeChatClient fakeChatClient() {
		return new FakeChatClient();
	}
}
