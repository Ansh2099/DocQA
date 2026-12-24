package com.docqa.ask;

import java.util.List;

public record ParsedAnswer(boolean found, String text, List<Integer> cited) {

	static ParsedAnswer notFound() {
		return new ParsedAnswer(false, null, List.of());
	}
}
