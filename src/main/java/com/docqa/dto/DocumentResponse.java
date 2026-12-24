package com.docqa.dto;

import com.docqa.document.DocumentStatus;
import com.docqa.document.FileType;
import java.time.Instant;
import java.util.UUID;

public record DocumentResponse(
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
