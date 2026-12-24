package com.docqa.pipeline;

import java.util.StringJoiner;

public final class VectorLiteral {

	private VectorLiteral() {
	}

	public static String of(float[] vector) {
		StringJoiner joiner = new StringJoiner(",", "[", "]");
		for (float value : vector) {
			joiner.add(Float.toString(value));
		}
		return joiner.toString();
	}
}
