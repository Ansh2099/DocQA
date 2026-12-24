package com.docqa.ask;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AnswerParserTest {

	@ParameterizedTest
	@ValueSource(strings = {"NOT_FOUND", "not_found", "  NOT_FOUND.", "Not found", "NOT FOUND [1]", "\"NOT_FOUND\"", "**NOT_FOUND**"})
	void notFoundInAnyFormIsNotFound(String reply) {
		assertThat(AnswerParser.parse(reply, 3).found()).isFalse();
	}

	@Test
	void citedAnswerIsFound() {
		ParsedAnswer parsed = AnswerParser.parse("New employees get 20 vacation days per year [1].", 3);

		assertThat(parsed.found()).isTrue();
		assertThat(parsed.text()).isEqualTo("New employees get 20 vacation days per year [1].");
		assertThat(parsed.cited()).containsExactly(1);
	}

	@Test
	void answerWithoutMarkersIsNotFound() {
		assertThat(AnswerParser.parse("New employees get 20 vacation days per year.", 3).found()).isFalse();
	}

	@Test
	void outOfRangeMarkersAreDroppedFromTextAndCitations() {
		ParsedAnswer parsed = AnswerParser.parse("Twenty days [1][7]. Ten sick days [0][2].", 3);

		assertThat(parsed.cited()).containsExactly(1, 2);
		assertThat(parsed.text()).isEqualTo("Twenty days [1]. Ten sick days [2].");
	}

	@Test
	void answerCitingOnlyInvalidSourcesIsNotFound() {
		assertThat(AnswerParser.parse("Twenty days [4].", 3).found()).isFalse();
	}

	@Test
	void citationsAreDeduplicatedInOrderOfFirstAppearance() {
		ParsedAnswer parsed = AnswerParser.parse("A [3]. B [1][3]. C [2][1].", 3);

		assertThat(parsed.cited()).containsExactly(3, 1, 2);
	}

	@Test
	void hugeNumbersAreNotMarkers() {
		assertThat(AnswerParser.parse("Twenty days [99999999999].", 3).found()).isFalse();
	}

	@Test
	void surroundingWhitespaceIsTrimmed() {
		assertThat(AnswerParser.parse("\n  Twenty days [1].  \n", 1).text()).isEqualTo("Twenty days [1].");
	}
}
