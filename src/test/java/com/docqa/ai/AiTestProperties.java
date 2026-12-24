package com.docqa.ai;

import com.docqa.config.DocQaProperties;
import java.time.Duration;

final class AiTestProperties {

	static final Duration READ_TIMEOUT = Duration.ofMillis(800);

	private AiTestProperties() {
	}

	static DocQaProperties.Ai ai(String baseUrl, String apiKey) {
		return new DocQaProperties.Ai(
				baseUrl,
				apiKey,
				Duration.ofSeconds(1),
				new DocQaProperties.Ai.Embedding("nomic-embed-text", 3, 32, READ_TIMEOUT, "search_document: ", "search_query: "),
				new DocQaProperties.Ai.Chat("llama3.2:3b", READ_TIMEOUT, 256));
	}
}
