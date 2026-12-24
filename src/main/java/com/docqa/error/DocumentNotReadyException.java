package com.docqa.error;

import org.springframework.http.HttpStatus;

public class DocumentNotReadyException extends ApiException {

	public DocumentNotReadyException() {
		super(HttpStatus.CONFLICT, "Document not ready yet.");
	}
}
