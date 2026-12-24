package com.docqa.pipeline.parse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.docqa.document.FileType;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class DocumentParserTest {

	private final DocumentParser parser = new DocumentParser();

	@Test
	void emptyFileIsPermanent() {
		assertThatThrownBy(() -> parser.parse(FileType.TEXT, new byte[0]))
				.isInstanceOf(PermanentProcessingException.class)
				.hasMessage("File is empty.");
	}

	@Test
	void whitespaceOnlyTextIsPermanent() {
		assertThatThrownBy(() -> parser.parse(FileType.MARKDOWN, " \n\t\n ".getBytes(StandardCharsets.UTF_8)))
				.isInstanceOf(PermanentProcessingException.class)
				.hasMessage("No readable text found in file.");
	}

	@Test
	void blankPagePdfIsPermanent() {
		assertThatThrownBy(() -> parser.parse(FileType.PDF, PdfFixtures.pdf("", "")))
				.isInstanceOf(PermanentProcessingException.class)
				.hasMessage("No readable text found in file.");
	}

	@Test
	void dropsBlankPagesAndKeepsPageNumbers() {
		List<PageText> pages = parser.parse(FileType.PDF, PdfFixtures.pdf("First page.", "", "Third page."));

		assertThat(pages).containsExactly(new PageText(1, "First page."), new PageText(3, "Third page."));
	}

	@Test
	void normalizesText() {
		List<PageText> pages = parser.parse(FileType.TEXT, "  Line one.\r\n\r\n\r\n\r\nLine   two.  ".getBytes(StandardCharsets.UTF_8));

		assertThat(pages).containsExactly(new PageText(null, "Line one.\n\nLine two."));
	}
}
