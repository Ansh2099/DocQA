package com.docqa.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record AskRequest(
		@NotBlank(message = "Question is required.") @Size(max = 2000, message = "Question is too long.") String question,
		@Size(max = 50, message = "Too many documents.") List<String> documentIds) {
}
