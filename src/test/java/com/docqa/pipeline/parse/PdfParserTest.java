package com.docqa.pipeline.parse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class PdfParserTest {

	@Test
	void extractsEachPageWithItsOneBasedNumber() {
		List<PageText> pages = PdfParser.parse(PdfFixtures.pdf("Vacation policy.", "Sick leave policy."));

		assertThat(pages).extracting(PageText::pageNumber).containsExactly(1, 2);
		assertThat(pages.get(0).text()).contains("Vacation policy.");
		assertThat(pages.get(1).text()).contains("Sick leave policy.");
	}

	@Test
	void blankPageGivesEmptyText() {
		List<PageText> pages = PdfParser.parse(PdfFixtures.pdf(""));

		assertThat(pages).hasSize(1);
		assertThat(pages.getFirst().text()).isBlank();
	}

	@Test
	void corruptPdfIsPermanent() {
		byte[] corrupt = "%PDF-1.7\nthis is not really a pdf".getBytes(StandardCharsets.US_ASCII);

		assertThatThrownBy(() -> PdfParser.parse(corrupt))
				.isInstanceOf(PermanentProcessingException.class)
				.hasMessageStartingWith("PDF could not be read: ");
	}

	@Test
	void passwordProtectedPdfIsPermanent() {
		assertThatThrownBy(() -> PdfParser.parse(PdfFixtures.passwordProtectedPdf("Secret plans.")))
				.isInstanceOf(PermanentProcessingException.class)
				.hasMessage("PDF could not be read: it is password-protected.");
	}
}
