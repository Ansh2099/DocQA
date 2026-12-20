package com.docqa.error;

import org.springframework.http.HttpStatus;

public class UnsupportedFileTypeException extends ApiException {

	public UnsupportedFileTypeException() {
		super(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported file type.");
	}
}
