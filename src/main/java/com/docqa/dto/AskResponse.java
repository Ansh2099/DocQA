package com.docqa.dto;

import java.util.List;
import java.util.UUID;

public record AskResponse(String answer, List<CitationResponse> citations, List<UUID> notReadyDocumentIds) {
}
