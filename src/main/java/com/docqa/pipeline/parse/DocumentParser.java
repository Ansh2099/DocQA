package com.docqa.pipeline.parse;

import com.docqa.document.FileType;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class DocumentParser {

	public List<PageText> parse(FileType fileType, byte[] content) {
		if (content.length == 0) {
			throw new PermanentProcessingException("File is empty.");
		}
		List<PageText> pages = switch (fileType) {
			case PDF -> PdfParser.parse(content);
			case MARKDOWN, TEXT -> TextParser.parse(content);
		};
		List<PageText> readable = pages.stream()
				.map(page -> new PageText(page.pageNumber(), TextNormalizer.normalize(page.text())))
				.filter(page -> !page.text().isEmpty())
				.toList();
		if (readable.isEmpty()) {
			throw new PermanentProcessingException("No readable text found in file.");
		}
		return readable;
	}
}
