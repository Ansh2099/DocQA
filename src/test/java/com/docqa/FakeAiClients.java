package com.docqa;

import com.docqa.ai.FakeEmbeddingClient;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
class FakeAiClients {

	@Bean
	@Primary
	FakeEmbeddingClient fakeEmbeddingClient() {
		return new FakeEmbeddingClient();
	}
}
