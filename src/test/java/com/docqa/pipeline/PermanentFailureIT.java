package com.docqa.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.document.DocumentStatus;
import com.docqa.pipeline.parse.PdfFixtures;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PermanentFailureIT extends PipelineIntegrationTest {

	static Stream<Arguments> unreadableFiles() {
		return Stream.of(
				Arguments.of("empty.txt", new byte[0], "File is empty."),
				Arguments.of("blank.txt", " \n\n\t ".getBytes(StandardCharsets.UTF_8), "No readable text found in file."),
				Arguments.of("blank.pdf", PdfFixtures.pdf(""), "No readable text found in file."),
				Arguments.of("corrupt.pdf", "%PDF-1.7\nnot a real pdf".getBytes(StandardCharsets.US_ASCII), null),
				Arguments.of("locked.pdf", PdfFixtures.passwordProtectedPdf("Secret."), "PDF could not be read: it is password-protected."),
				Arguments.of("latin1.md", "Café".getBytes(StandardCharsets.ISO_8859_1), "File is not valid UTF-8 text."));
	}

	@ParameterizedTest
	@MethodSource("unreadableFiles")
	void unreadableFileIsDeadOnTheFirstAttemptWithoutCallingTheAi(String filename, byte[] content, String expectedError) {
		UUID id = uploadBytes(filename, content);

		processNext();

		assertThat(status(id)).isEqualTo(DocumentStatus.DEAD);
		assertThat(attempts(id)).isEqualTo(1);
		if (expectedError == null) {
			assertThat(lastError(id)).startsWith("PDF could not be read: ");
		}
		else {
			assertThat(lastError(id)).isEqualTo(expectedError);
		}
		assertThat(embeddings.calls()).isEmpty();
		assertThat(chunkCount(id)).isZero();
		assertThat(jdbc.sql("SELECT next_retry_at IS NULL AND lease_token IS NULL FROM documents WHERE id = :id")
				.param("id", id).query(Boolean.class).single()).isTrue();
	}
}
