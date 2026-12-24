package com.docqa.pipeline.parse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

public final class PdfFixtures {

	private PdfFixtures() {
	}

	public static byte[] pdf(String... pageTexts) {
		try (PDDocument document = new PDDocument()) {
			addPages(document, pageTexts);
			return save(document);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public static byte[] passwordProtectedPdf(String text) {
		try (PDDocument document = new PDDocument()) {
			addPages(document, text);
			document.protect(new StandardProtectionPolicy("owner", "secret", new AccessPermission()));
			return save(document);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static void addPages(PDDocument document, String... pageTexts) throws IOException {
		PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
		for (String text : pageTexts) {
			PDPage page = new PDPage();
			document.addPage(page);
			if (text.isEmpty()) {
				continue;
			}
			try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
				stream.beginText();
				stream.setFont(font, 12);
				stream.newLineAtOffset(72, 720);
				stream.showText(text);
				stream.endText();
			}
		}
	}

	private static byte[] save(PDDocument document) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		document.save(out);
		return out.toByteArray();
	}
}
