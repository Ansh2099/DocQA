package com.docqa.pipeline.parse;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class TextParser {

	private static final String BYTE_ORDER_MARK = "\uFEFF";

	private TextParser() {
	}

	public static List<PageText> parse(byte[] content) {
		String text;
		try {
			text = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(content))
					.toString();
		}
		catch (CharacterCodingException e) {
			throw new PermanentProcessingException("File is not valid UTF-8 text.");
		}
		if (text.startsWith(BYTE_ORDER_MARK)) {
			text = text.substring(BYTE_ORDER_MARK.length());
		}
		return List.of(new PageText(null, text));
	}
}
