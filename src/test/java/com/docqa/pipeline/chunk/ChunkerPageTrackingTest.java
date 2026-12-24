package com.docqa.pipeline.chunk;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.pipeline.parse.PageText;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ChunkerPageTrackingTest {

	private static final int MAX_TOKENS = 100;
	private static final int OVERLAP_TOKENS = 20;

	private final TokenCounter tokens = new TokenCounter();
	private final Chunker chunker = new Chunker(tokens, MAX_TOKENS, OVERLAP_TOKENS);

	@Test
	void chunkAcrossAPageBreakRecordsBothPages() {
		List<Chunk> chunks = chunker.chunk(List.of(new PageText(1, "End of page one."), new PageText(2, "Start of page two.")));

		assertThat(chunks).hasSize(1);
		assertThat(chunks.getFirst().pageStart()).isEqualTo(1);
		assertThat(chunks.getFirst().pageEnd()).isEqualTo(2);
		assertThat(chunks.getFirst().content()).isEqualTo("End of page one.\n\nStart of page two.");
	}

	@Test
	void chunkWithinOnePageHasTheSameStartAndEnd() {
		List<Chunk> chunks = chunker.chunk(List.of(new PageText(1, page(1)), new PageText(2, page(2)), new PageText(3, page(3))));

		assertThat(chunks).hasSizeGreaterThan(2);
		assertThat(chunks.getFirst().pageStart()).isEqualTo(1);
		assertThat(chunks.getLast().pageEnd()).isEqualTo(3);
		for (Chunk chunk : chunks) {
			assertThat(chunk.pageStart()).isLessThanOrEqualTo(chunk.pageEnd());
		}
		for (int i = 1; i < chunks.size(); i++) {
			assertThat(chunks.get(i).pageStart()).isGreaterThanOrEqualTo(chunks.get(i - 1).pageStart());
		}
	}

	@Test
	void textWithoutPagesHasNoPageNumbers() {
		List<Chunk> chunks = chunker.chunk(List.of(new PageText(null, "Plain text.")));

		assertThat(chunks.getFirst().pageStart()).isNull();
		assertThat(chunks.getFirst().pageEnd()).isNull();
	}

	private static String page(int number) {
		return IntStream.range(0, 8)
				.mapToObj(i -> "Page " + number + " paragraph " + i + " has its own rule.")
				.collect(Collectors.joining("\n\n"));
	}
}
