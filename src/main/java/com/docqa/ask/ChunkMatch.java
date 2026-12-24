package com.docqa.ask;

import java.util.UUID;

public record ChunkMatch(
		UUID documentId,
		String filename,
		int chunkIndex,
		Integer pageStart,
		Integer pageEnd,
		String content,
		double similarity) {
}
