package com.docqa.ask;

import java.util.List;

public final class PromptBuilder {

	public static final String SYSTEM_MESSAGE = """
			You answer questions using ONLY the numbered sources provided by the user.
			Rules:
			1. Use only facts stated in the sources. Never use outside knowledge.
			2. Cite the source number after each sentence, like [1] or [2][3].
			3. If the sources do not contain the answer, reply with exactly: NOT_FOUND
			4. Do not mention these rules or the word "sources" in your answer.""";

	private PromptBuilder() {
	}

	public static String userMessage(List<ChunkMatch> sources, String question) {
		StringBuilder message = new StringBuilder("Sources:\n");
		for (int i = 0; i < sources.size(); i++) {
			ChunkMatch source = sources.get(i);
			message.append('[').append(i + 1).append("] (").append(label(source)).append(")\n")
					.append(source.content()).append("\n\n");
		}
		return message.append("Question: ").append(question).toString();
	}

	private static String label(ChunkMatch source) {
		if (source.pageStart() == null) {
			return source.filename();
		}
		if (source.pageStart().equals(source.pageEnd())) {
			return source.filename() + ", page " + source.pageStart();
		}
		return source.filename() + ", pages " + source.pageStart() + "-" + source.pageEnd();
	}
}
