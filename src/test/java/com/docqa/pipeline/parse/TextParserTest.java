package com.docqa.pipeline.parse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class TextParserTest {

	@Test
	void returnsOnePageWithoutPageNumber() {
		List<PageText> pages = TextParser.parse("Hello, world.".getBytes(StandardCharsets.UTF_8));

		assertThat(pages).containsExactly(new PageText(null, "Hello, world."));
	}

	@Test
	void stripsByteOrderMark() {
		byte[] withBom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'H', 'i'};

		assertThat(TextParser.parse(withBom).getFirst().text()).isEqualTo("Hi");
	}

	@Test
	void keepsNonAsciiText() {
		assertThat(TextParser.parse("Café über naïve".getBytes(StandardCharsets.UTF_8)).getFirst().text())
				.isEqualTo("Café über naïve");
	}

	@Test
	void invalidUtf8IsPermanent() {
		byte[] latin1 = "Café".getBytes(StandardCharsets.ISO_8859_1);

		assertThatThrownBy(() -> TextParser.parse(latin1))
				.isInstanceOf(PermanentProcessingException.class)
				.hasMessage("File is not valid UTF-8 text.");
	}
}
