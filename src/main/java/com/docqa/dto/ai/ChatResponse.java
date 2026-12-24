package com.docqa.dto.ai;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record ChatResponse(List<Choice> choices) {

	public record Choice(ChatMessage message, @JsonProperty("finish_reason") String finishReason) {
	}
}
