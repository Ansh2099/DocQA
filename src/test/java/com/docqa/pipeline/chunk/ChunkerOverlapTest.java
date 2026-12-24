package com.docqa.pipeline.chunk;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.pipeline.parse.PageText;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ChunkerOverlapTest {

	private static final int MAX_TOKENS = 100;
	private static final int OVERLAP_TOKENS = 40;

	private final TokenCounter tokens = new TokenCounter();
	private final Chunker chunker = new Chunker(tokens, MAX_TOKENS, OVERLAP_TOKENS);

	@Test
	void nextChunkStartsWithTheTrailingWholeParagraphsOfThePrevious() {
		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, String.join("\n\n", paragraphs(30)))));

		assertThat(chunks).hasSizeGreaterThan(2);
		for (int i = 1; i < chunks.size(); i++) {
			List<String> previous = List.of(chunks.get(i - 1).content().split("\n\n"));
			List<String> current = List.of(chunks.get(i).content().split("\n\n"));
			int start = previous.indexOf(current.getFirst());
			assertThat(start).isPositive();
			assertThat(current.subList(0, previous.size() - start)).isEqualTo(previous.subList(start, previous.size()));
		}
	}

	@Test
	void overlapIsAtMostOverlapTokens() {
		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, String.join("\n\n", paragraphs(30)))));

		for (int i = 1; i < chunks.size(); i++) {
			List<String> previous = List.of(chunks.get(i - 1).content().split("\n\n"));
			List<String> current = List.of(chunks.get(i).content().split("\n\n"));
			List<String> shared = current.stream().filter(previous::contains).toList();
			assertThat(shared).isNotEmpty();
			assertThat(tokens.count(String.join("\n\n", shared))).isLessThanOrEqualTo(OVERLAP_TOKENS);
		}
	}

	@Test
	void overlapNeverRepeatsAWholeChunk() {
		String big = IntStream.range(0, 12).mapToObj(i -> "detail" + i).collect(Collectors.joining(" ")) + ".";
		String text = IntStream.range(0, 5).mapToObj(i -> "Section " + i + " " + big + " " + big).collect(Collectors.joining("\n\n"));
		Chunker wideOverlap = new Chunker(tokens, MAX_TOKENS, 90);

		List<Chunk> chunks = wideOverlap.chunk(List.of(new PageText(null, text)));

		assertThat(chunks).hasSize(5);
		for (int i = 0; i < chunks.size(); i++) {
			assertThat(chunks.get(i).content()).startsWith("Section " + i + " ");
		}
	}

	@Test
	void zeroOverlapSharesNothing() {
		Chunker noOverlap = new Chunker(tokens, MAX_TOKENS, 0);

		List<Chunk> chunks = noOverlap.chunk(List.of(new PageText(null, String.join("\n\n", paragraphs(30)))));

		String joined = chunks.stream().map(Chunk::content).collect(Collectors.joining("\n\n"));
		assertThat(joined).isEqualTo(String.join("\n\n", paragraphs(30)));
	}

	private static List<String> paragraphs(int count) {
		return IntStream.range(0, count)
				.mapToObj(i -> "Paragraph " + i + " covers rule " + i + " of the handbook.")
				.toList();
	}
}
