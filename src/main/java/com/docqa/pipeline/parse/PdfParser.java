package com.docqa.pipeline.parse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

public final class PdfParser {

	private PdfParser() {
	}

	public static List<PageText> parse(byte[] content) {
		try (PDDocument document = Loader.loadPDF(content)) {
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setLineSeparator("\n");
			stripper.setParagraphEnd("\n");
			List<PageText> pages = new ArrayList<>();
			for (int page = 1; page <= document.getNumberOfPages(); page++) {
				stripper.setStartPage(page);
				stripper.setEndPage(page);
				pages.add(new PageText(page, stripper.getText(document)));
			}
			return pages;
		}
		catch (InvalidPasswordException e) {
			throw new PermanentProcessingException("PDF could not be read: it is password-protected.");
		}
		catch (IOException e) {
			throw new PermanentProcessingException("PDF could not be read: " + e.getMessage());
		}
	}
}
