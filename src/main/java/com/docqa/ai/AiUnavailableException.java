package com.docqa.ai;

public class AiUnavailableException extends RuntimeException {

	public AiUnavailableException(String reason) {
		super(reason);
	}

	public AiUnavailableException(String reason, Throwable cause) {
		super(reason, cause);
	}
}
