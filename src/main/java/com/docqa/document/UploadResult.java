package com.docqa.document;

import com.docqa.dto.DocumentResponse;

public record UploadResult(DocumentResponse document, boolean created) {
}
