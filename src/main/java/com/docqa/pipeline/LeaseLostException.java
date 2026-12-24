package com.docqa.pipeline;

import java.util.UUID;

public class LeaseLostException extends RuntimeException {

	public LeaseLostException(UUID documentId) {
		super("Lease lost for document " + documentId);
	}
}
