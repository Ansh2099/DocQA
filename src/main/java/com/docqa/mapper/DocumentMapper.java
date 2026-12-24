package com.docqa.mapper;

import com.docqa.document.DocumentRow;
import com.docqa.dto.DocumentResponse;
import org.springframework.stereotype.Component;

@Component
public class DocumentMapper {

	public DocumentResponse toResponse(DocumentRow row) {
		if (row == null) {
			return null;
		}
		return new DocumentResponse(
				row.id(),
				row.filename(),
				row.fileType(),
				row.sizeBytes(),
				row.status(),
				row.attemptCount(),
				row.lastError(),
				row.nextRetryAt(),
				row.chunkCount(),
				row.createdAt(),
				row.updatedAt());
	}
}
