package com.docqa.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("docqa")
public record DocQaProperties(
		@NotBlank String apiKey,
		@Valid @NotNull Worker worker,
		@Valid @NotNull Chunking chunking,
		@Valid @NotNull Retrieval retrieval,
		@Valid @NotNull Ai ai) {

	public record Worker(
			boolean enabled,
			@Positive int concurrency,
			@NotNull Duration pollInterval,
			@NotNull Duration leaseDuration,
			@Positive int maxAttempts,
			@NotNull Duration backoffBase,
			@NotNull Duration backoffCap) {
	}

	public record Chunking(
			@Positive int maxTokens,
			@PositiveOrZero int overlapTokens) {
	}

	public record Retrieval(
			@Positive int topK,
			@DecimalMin("0.0") @DecimalMax("1.0") double minSimilarity) {
	}

	public record Ai(
			@NotBlank String baseUrl,
			String apiKey,
			@NotNull Duration connectTimeout,
			@Valid @NotNull Embedding embedding,
			@Valid @NotNull Chat chat) {

		public record Embedding(
				@NotBlank String model,
				@Positive int dimensions,
				@Positive int batchSize,
				@NotNull Duration readTimeout,
				@NotNull String documentPrefix,
				@NotNull String queryPrefix) {
		}

		public record Chat(
				@NotBlank String model,
				@NotNull Duration readTimeout,
				@Positive int maxTokens) {
		}
	}
}
