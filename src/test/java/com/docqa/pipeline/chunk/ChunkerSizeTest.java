package com.docqa.pipeline.chunk;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.pipeline.parse.PageText;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ChunkerSizeTest {

	private static final int MAX_TOKENS = 100;
	private static final int OVERLAP_TOKENS = 20;

	private final TokenCounter tokens = new TokenCounter();
	private final Chunker chunker = new Chunker(tokens, MAX_TOKENS, OVERLAP_TOKENS);

	@Test
	void shortTextIsOneChunk() {
		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, "Vacation is 20 days.\n\nSick leave is 10 days.")));

		assertThat(chunks).hasSize(1);
		assertThat(chunks.getFirst().content()).isEqualTo("Vacation is 20 days.\n\nSick leave is 10 days.");
		assertThat(chunks.getFirst().index()).isZero();
		assertThat(chunks.getFirst().tokenCount()).isEqualTo(tokens.count(chunks.getFirst().content()));
	}

	@Test
	void noChunkExceedsMaxTokens() {
		String text = IntStream.range(0, 40)
				.mapToObj(i -> "Paragraph " + i + " explains rule number " + i + " of the employee handbook in some detail.")
				.collect(Collectors.joining("\n\n"));

		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, text)));

		assertThat(chunks).hasSizeGreaterThan(1);
		assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.tokenCount()).isLessThanOrEqualTo(MAX_TOKENS));
	}

	@Test
	void indexesAreSequentialFromZero() {
		String text = IntStream.range(0, 40)
				.mapToObj(i -> "Paragraph " + i + " explains rule number " + i + " of the handbook.")
				.collect(Collectors.joining("\n\n"));

		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, text)));

		assertThat(chunks).extracting(Chunk::index).containsExactlyElementsOf(IntStream.range(0, chunks.size()).boxed().toList());
	}

	@Test
	void longParagraphSplitsOnSentenceBoundaries() {
		String paragraph = IntStream.range(0, 30)
				.mapToObj(i -> "Sentence " + i + " describes one more detail of the policy.")
				.collect(Collectors.joining(" "));

		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, paragraph)));

		assertThat(chunks).hasSizeGreaterThan(1);
		assertThat(chunks).allSatisfy(chunk -> {
			assertThat(chunk.tokenCount()).isLessThanOrEqualTo(MAX_TOKENS);
			assertThat(chunk.content()).startsWith("Sentence ").endsWith("policy.");
		});
	}

	@Test
	void oversizedSentenceIsHardSplitOnWords() {
		String sentence = IntStream.range(0, 300).mapToObj(i -> "word" + i).collect(Collectors.joining(" ")) + ".";

		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, sentence)));

		assertThat(chunks).hasSizeGreaterThan(1);
		assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.tokenCount()).isLessThanOrEqualTo(MAX_TOKENS));
		assertThat(String.join(" ", chunks.stream().map(Chunk::content).toList())).contains("word0 ", "word299.");
	}

	@Test
	void oversizedWordIsSplitByCharacters() {
		String word = "x".repeat(5000);

		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, word)));

		assertThat(chunks).hasSizeGreaterThan(1);
		assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.tokenCount()).isLessThanOrEqualTo(MAX_TOKENS));
		assertThat(chunks.stream().mapToInt(chunk -> chunk.content().length()).sum()).isGreaterThanOrEqualTo(word.length());
	}

	@Test
	void lineBreaksInsideAParagraphBecomeSpaces() {
		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, "A line that\nwraps here.")));

		assertThat(chunks.getFirst().content()).isEqualTo("A line that wraps here.");
	}
}
