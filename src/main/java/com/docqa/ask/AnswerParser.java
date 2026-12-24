package com.docqa.ask;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AnswerParser {

	private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3})]");

	private AnswerParser() {
	}

	public static ParsedAnswer parse(String reply, int sourceCount) {
		String text = reply.strip();
		if (text.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT).startsWith("NOTFOUND")) {
			return ParsedAnswer.notFound();
		}
		Set<Integer> cited = new LinkedHashSet<>();
		StringBuilder kept = new StringBuilder();
		Matcher marker = MARKER.matcher(text);
		while (marker.find()) {
			int source = Integer.parseInt(marker.group(1));
			boolean valid = source >= 1 && source <= sourceCount;
			if (valid) {
				cited.add(source);
			}
			marker.appendReplacement(kept, valid ? Matcher.quoteReplacement(marker.group()) : "");
		}
		marker.appendTail(kept);
		if (cited.isEmpty()) {
			return ParsedAnswer.notFound();
		}
		return new ParsedAnswer(true, kept.toString().strip(), List.copyOf(cited));
	}
}
