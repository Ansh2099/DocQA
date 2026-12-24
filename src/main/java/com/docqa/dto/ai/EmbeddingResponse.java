package com.docqa.dto.ai;

import java.util.List;

public record EmbeddingResponse(List<Item> data) {

	public record Item(int index, float[] embedding) {
	}
}
