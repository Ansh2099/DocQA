package com.docqa.dto.ai;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record ChatRequest(
		String model,
		List<ChatMessage> messages,
		double temperature,
		@JsonProperty("max_tokens") int maxTokens,
		boolean stream) {
}
