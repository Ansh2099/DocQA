package com.docqa.pipeline.parse;

public final class TextNormalizer {

	private TextNormalizer() {
	}

	public static String normalize(String text) {
		return text.replace("\u0000", "")
				.replace("\r\n", "\n")
				.replace('\r', '\n')
				.replaceAll("[ \\t\\x0B\\f\\u00A0]+", " ")
				.replaceAll(" ?\n ?", "\n")
				.replaceAll("\n{3,}", "\n\n")
				.strip();
	}
}
