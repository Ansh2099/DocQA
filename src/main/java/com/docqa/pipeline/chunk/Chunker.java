package com.docqa.pipeline.chunk;

import com.docqa.config.DocQaProperties;
import com.docqa.pipeline.parse.PageText;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class Chunker {

	private static final int SEPARATOR_TOKENS = 1;

	private final TokenCounter tokens;
	private final int maxTokens;
	private final int overlapTokens;

	@Autowired
	public Chunker(TokenCounter tokens, DocQaProperties properties) {
		this(tokens, properties.chunking().maxTokens(), properties.chunking().overlapTokens());
	}

	Chunker(TokenCounter tokens, int maxTokens, int overlapTokens) {
		this.tokens = tokens;
		this.maxTokens = maxTokens;
		this.overlapTokens = overlapTokens;
	}

	public List<Chunk> chunk(List<PageText> pages) {
		return pack(splitIntoUnits(pages));
	}

	private List<Unit> splitIntoUnits(List<PageText> pages) {
		List<Unit> units = new ArrayList<>();
		for (PageText page : pages) {
			for (String rawParagraph : page.text().split("\n\n")) {
				String paragraph = rawParagraph.replace('\n', ' ').strip();
				if (paragraph.isEmpty()) {
					continue;
				}
				int paragraphTokens = tokens.count(paragraph);
				if (paragraphTokens <= maxTokens) {
					units.add(new Unit(paragraph, page.pageNumber(), paragraphTokens, true));
					continue;
				}
				boolean startsParagraph = true;
				for (String piece : splitLongParagraph(paragraph)) {
					units.add(new Unit(piece, page.pageNumber(), tokens.count(piece), startsParagraph));
					startsParagraph = false;
				}
			}
		}
		return units;
	}

	private List<String> splitLongParagraph(String paragraph) {
		List<String> pieces = new ArrayList<>();
		BreakIterator sentences = BreakIterator.getSentenceInstance(Locale.ROOT);
		sentences.setText(paragraph);
		int start = sentences.first();
		for (int end = sentences.next(); end != BreakIterator.DONE; start = end, end = sentences.next()) {
			String sentence = paragraph.substring(start, end).strip();
			if (sentence.isEmpty()) {
				continue;
			}
			if (tokens.count(sentence) <= maxTokens) {
				pieces.add(sentence);
			}
			else {
				pieces.addAll(splitByWords(sentence));
			}
		}
		return pieces;
	}

	private List<String> splitByWords(String sentence) {
		List<String> pieces = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		int currentTokens = 0;
		for (String word : sentence.split(" ")) {
			int wordTokens = tokens.count(word) + SEPARATOR_TOKENS;
			if (wordTokens > maxTokens) {
				if (!current.isEmpty()) {
					pieces.add(current.toString());
					current.setLength(0);
					currentTokens = 0;
				}
				pieces.addAll(splitByCharacters(word));
				continue;
			}
			if (currentTokens + wordTokens > maxTokens && !current.isEmpty()) {
				pieces.add(current.toString());
				current.setLength(0);
				currentTokens = 0;
			}
			if (!current.isEmpty()) {
				current.append(' ');
			}
			current.append(word);
			currentTokens += wordTokens;
		}
		if (!current.isEmpty()) {
			pieces.add(current.toString());
		}
		return pieces;
	}

	private List<String> splitByCharacters(String word) {
		List<String> pieces = new ArrayList<>();
		int start = 0;
		while (start < word.length()) {
			int end = word.length();
			while (tokens.count(word.substring(start, end)) > maxTokens) {
				end = start + (end - start) / 2;
			}
			pieces.add(word.substring(start, end));
			start = end;
		}
		return pieces;
	}

	private List<Chunk> pack(List<Unit> units) {
		List<Chunk> chunks = new ArrayList<>();
		List<Unit> current = new ArrayList<>();
		for (Unit unit : units) {
			if (!current.isEmpty() && tokensWith(current, unit) > maxTokens) {
				chunks.add(toChunk(chunks.size(), current));
				current = overlapTail(current);
				if (!current.isEmpty() && tokensWith(current, unit) > maxTokens) {
					current = new ArrayList<>();
				}
			}
			current.add(unit);
		}
		if (!current.isEmpty()) {
			chunks.add(toChunk(chunks.size(), current));
		}
		return chunks;
	}

	private List<Unit> overlapTail(List<Unit> chunkUnits) {
		List<Unit> tail = new ArrayList<>();
		int tailTokens = 0;
		for (int i = chunkUnits.size() - 1; i > 0; i--) {
			Unit unit = chunkUnits.get(i);
			int withUnit = tailTokens + unit.tokens() + (tail.isEmpty() ? 0 : SEPARATOR_TOKENS);
			if (withUnit > overlapTokens) {
				break;
			}
			tail.addFirst(unit);
			tailTokens = withUnit;
		}
		return tail;
	}

	private static int tokensWith(List<Unit> current, Unit next) {
		int total = next.tokens();
		for (Unit unit : current) {
			total += unit.tokens() + SEPARATOR_TOKENS;
		}
		return total;
	}

	private Chunk toChunk(int index, List<Unit> units) {
		StringBuilder content = new StringBuilder();
		for (Unit unit : units) {
			if (!content.isEmpty()) {
				content.append(unit.startsParagraph() ? "\n\n" : " ");
			}
			content.append(unit.text());
		}
		String text = content.toString();
		return new Chunk(index, text, tokens.count(text), units.getFirst().page(), units.getLast().page());
	}

	private record Unit(String text, Integer page, int tokens, boolean startsParagraph) {
	}
}
