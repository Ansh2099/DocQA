package com.docqa.dto;

import java.util.UUID;

public record CitationResponse(
		int source,
		UUID documentId,
		String filename,
		int chunkIndex,
		Integer pageStart,
		Integer pageEnd,
		double similarity,
		String excerpt) {
}
