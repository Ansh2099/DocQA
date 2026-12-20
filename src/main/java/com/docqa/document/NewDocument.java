package com.docqa.document;

public record NewDocument(
		String filename,
		FileType fileType,
		long sizeBytes,
		String contentHash,
		byte[] content) {
}
