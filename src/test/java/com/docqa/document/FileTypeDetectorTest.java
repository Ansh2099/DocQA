package com.docqa.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.docqa.error.UnsupportedFileTypeException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FileTypeDetectorTest {

	private static final byte[] TEXT = "hello".getBytes(StandardCharsets.UTF_8);
	private static final byte[] PDF = "%PDF-1.7\n...".getBytes(StandardCharsets.US_ASCII);

	private final FileTypeDetector detector = new FileTypeDetector();

	@Test
	void detectsPdfWithMagicBytes() {
		assertThat(detector.detect("report.pdf", PDF)).isEqualTo(FileType.PDF);
	}

	@ParameterizedTest
	@ValueSource(strings = {"notes.md", "notes.markdown", "NOTES.MD"})
	void detectsMarkdown(String filename) {
		assertThat(detector.detect(filename, TEXT)).isEqualTo(FileType.MARKDOWN);
	}

	@ParameterizedTest
	@ValueSource(strings = {"notes.txt", "Notes.TXT", "archive.tar.txt"})
	void detectsText(String filename) {
		assertThat(detector.detect(filename, TEXT)).isEqualTo(FileType.TEXT);
	}

	@Test
	void acceptsEmptyPdfSoThePipelineCanMarkItDead() {
		assertThat(detector.detect("empty.pdf", new byte[0])).isEqualTo(FileType.PDF);
	}

	@Test
	void rejectsPdfExtensionWithoutMagicBytes() {
		assertThatThrownBy(() -> detector.detect("fake.pdf", TEXT))
				.isInstanceOf(UnsupportedFileTypeException.class)
				.hasMessage("Unsupported file type.");
	}

	@Test
	void rejectsTooShortPdf() {
		assertThatThrownBy(() -> detector.detect("short.pdf", "%PD".getBytes(StandardCharsets.US_ASCII)))
				.isInstanceOf(UnsupportedFileTypeException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = {"letter.docx", "image.png", "README", "pdf", "notes.md.exe", ""})
	void rejectsOtherFiles(String filename) {
		assertThatThrownBy(() -> detector.detect(filename, TEXT))
				.isInstanceOf(UnsupportedFileTypeException.class);
	}

	@Test
	void rejectsMissingFilename() {
		assertThatThrownBy(() -> detector.detect(null, TEXT))
				.isInstanceOf(UnsupportedFileTypeException.class);
	}
}
