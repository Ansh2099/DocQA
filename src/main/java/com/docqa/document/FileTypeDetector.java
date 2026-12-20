package com.docqa.document;

import com.docqa.error.UnsupportedFileTypeException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class FileTypeDetector {

	private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

	public FileType detect(String filename, byte[] content) {
		return switch (extensionOf(filename)) {
			case "pdf" -> {
				if (content.length > 0 && !startsWithPdfMagic(content)) {
					throw new UnsupportedFileTypeException();
				}
				yield FileType.PDF;
			}
			case "md", "markdown" -> FileType.MARKDOWN;
			case "txt" -> FileType.TEXT;
			default -> throw new UnsupportedFileTypeException();
		};
	}

	private static String extensionOf(String filename) {
		if (filename == null) {
			return "";
		}
		int dot = filename.lastIndexOf('.');
		return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	private static boolean startsWithPdfMagic(byte[] content) {
		return content.length >= PDF_MAGIC.length
				&& Arrays.equals(content, 0, PDF_MAGIC.length, PDF_MAGIC, 0, PDF_MAGIC.length);
	}
}
