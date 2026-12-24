package com.docqa.document;

import java.time.Instant;
import java.util.UUID;

public record DocumentRow(
		UUID id,
		String filename,
		FileType fileType,
		long sizeBytes,
		DocumentStatus status,
		int attemptCount,
		String lastError,
		Instant nextRetryAt,
		int chunkCount,
		Instant createdAt,
		Instant updatedAt) {
}
