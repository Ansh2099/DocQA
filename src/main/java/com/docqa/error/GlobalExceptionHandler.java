package com.docqa.error;

import com.docqa.ai.AiUnavailableException;
import com.docqa.dto.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
public class GlobalExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(ApiException.class)
	ResponseEntity<ErrorResponse> handleApiException(ApiException e) {
		return error(e.status(), e.getMessage());
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	ResponseEntity<ErrorResponse> handleTooLarge(MaxUploadSizeExceededException e) {
		return error(HttpStatus.CONTENT_TOO_LARGE, "File too large.");
	}

	@ExceptionHandler({MissingServletRequestPartException.class, MultipartException.class})
	ResponseEntity<ErrorResponse> handleMissingFile(Exception e) {
		return error(HttpStatus.BAD_REQUEST, "File is required.");
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<ErrorResponse> handleInvalidRequest(MethodArgumentNotValidException e) {
		String message = e.getBindingResult().getFieldErrors().stream()
				.map(FieldError::getDefaultMessage)
				.sorted()
				.findFirst()
				.orElse("Invalid request body.");
		return error(HttpStatus.BAD_REQUEST, message);
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException e) {
		return error(HttpStatus.BAD_REQUEST, "Invalid request body.");
	}

	@ExceptionHandler(AiUnavailableException.class)
	ResponseEntity<ErrorResponse> handleAiUnavailable(AiUnavailableException e) {
		log.warn("AI service unavailable: {}", e.getMessage());
		return error(HttpStatus.SERVICE_UNAVAILABLE, "AI service unavailable, try again.");
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ErrorResponse> handleUnexpected(Exception e) {
		if (e instanceof org.springframework.web.ErrorResponse frameworkError) {
			HttpStatusCode status = frameworkError.getStatusCode();
			return error(status, HttpStatus.valueOf(status.value()).getReasonPhrase() + ".");
		}
		log.error("Unhandled error", e);
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error.");
	}

	private static ResponseEntity<ErrorResponse> error(HttpStatusCode status, String message) {
		return ResponseEntity.status(status).body(new ErrorResponse(message));
	}
}
