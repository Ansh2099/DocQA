package com.docqa.ask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PromptBuilderTest {

	@Test
	void numbersSourcesFromOneWithFilenameAndPages() {
		List<ChunkMatch> sources = List.of(
				match("handbook.pdf", 4, 4, "Vacation is 20 days."),
				match("handbook.pdf", 5, 6, "Sick leave is 10 days."),
				match("notes.md", null, null, "Parking opens at seven."));

		String message = PromptBuilder.userMessage(sources, "How many vacation days?");

		assertThat(message).isEqualTo("""
				Sources:
				[1] (handbook.pdf, page 4)
				Vacation is 20 days.

				[2] (handbook.pdf, pages 5-6)
				Sick leave is 10 days.

				[3] (notes.md)
				Parking opens at seven.

				Question: How many vacation days?""");
	}

	@Test
	void systemMessageCarriesTheGroundingRules() {
		assertThat(PromptBuilder.SYSTEM_MESSAGE)
				.contains("ONLY the numbered sources")
				.contains("Never use outside knowledge")
				.contains("like [1] or [2][3]")
				.contains("reply with exactly: NOT_FOUND");
	}

	private static ChunkMatch match(String filename, Integer pageStart, Integer pageEnd, String content) {
		return new ChunkMatch(UUID.randomUUID(), filename, 0, pageStart, pageEnd, content, 0.8);
	}
}
