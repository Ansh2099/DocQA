package com.docqa.dto.ai;

import java.util.List;

public record EmbeddingRequest(String model, List<String> input) {
}
