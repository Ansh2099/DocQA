package com.docqa.document;

import com.fasterxml.jackson.annotation.JsonValue;

public enum DocumentStatus {
	UPLOADED("Uploaded"),
	PARSING("Parsing"),
	CHUNKING("Chunking"),
	EMBEDDING("Embedding"),
	READY("Ready"),
	FAILED("Failed"),
	DEAD("Dead");

	private final String label;

	DocumentStatus(String label) {
		this.label = label;
	}

	@JsonValue
	public String label() {
		return label;
	}
}
