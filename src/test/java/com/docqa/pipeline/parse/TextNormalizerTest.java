package com.docqa.pipeline.parse;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextNormalizerTest {

	@Test
	void removesNullCharacters() {
		assertThat(TextNormalizer.normalize("a\u0000b")).isEqualTo("ab");
	}

	@Test
	void convertsWindowsAndOldMacLineEndings() {
		assertThat(TextNormalizer.normalize("a\r\nb\rc")).isEqualTo("a\nb\nc");
	}

	@Test
	void collapsesSpacesTabsAndNonBreakingSpaces() {
		assertThat(TextNormalizer.normalize("a  \t b  c")).isEqualTo("a b c");
	}

	@Test
	void trimsSpacesAroundLineBreaks() {
		assertThat(TextNormalizer.normalize("a  \n  b")).isEqualTo("a\nb");
	}

	@Test
	void keepsParagraphBreaksButCollapsesLongerGaps() {
		assertThat(TextNormalizer.normalize("a\n\nb\n\n\n\n\nc")).isEqualTo("a\n\nb\n\nc");
	}

	@Test
	void stripsLeadingAndTrailingWhitespace() {
		assertThat(TextNormalizer.normalize("  \n a \n ")).isEqualTo("a");
	}
}
