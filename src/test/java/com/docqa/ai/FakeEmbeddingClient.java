package com.docqa.ai;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class FakeEmbeddingClient implements EmbeddingClient {

	public static final int DIMENSIONS = 768;
	public static final String FAILURE = "Embedding call failed: fake outage";

	private final List<List<String>> calls = new ArrayList<>();
	private int failuresLeft;
	private String failureMessage = FAILURE;

	@Override
	public synchronized List<float[]> embed(List<String> inputs) {
		calls.add(List.copyOf(inputs));
		if (failuresLeft > 0) {
			failuresLeft--;
			throw new AiUnavailableException(failureMessage);
		}
		return inputs.stream().map(FakeEmbeddingClient::vector).toList();
	}

	public synchronized void failNext(int times) {
		failuresLeft = times;
	}

	public synchronized void failAlways() {
		failuresLeft = Integer.MAX_VALUE;
	}

	public synchronized void failAlwaysWith(String message) {
		failuresLeft = Integer.MAX_VALUE;
		failureMessage = message;
	}

	public synchronized List<List<String>> calls() {
		return List.copyOf(calls);
	}

	public synchronized void reset() {
		calls.clear();
		failuresLeft = 0;
		failureMessage = FAILURE;
	}

	public static float[] vector(String text) {
		float[] vector = new float[DIMENSIONS];
		for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
			if (!word.isEmpty()) {
				vector[Math.floorMod(hash(word), DIMENSIONS)] += 1;
			}
		}
		double length = 0;
		for (float value : vector) {
			length += value * value;
		}
		if (length == 0) {
			vector[0] = 1;
			return vector;
		}
		float norm = (float) Math.sqrt(length);
		for (int i = 0; i < DIMENSIONS; i++) {
			vector[i] /= norm;
		}
		return vector;
	}

	private static int hash(String word) {
		int hash = 0x811C9DC5;
		for (byte b : word.getBytes(StandardCharsets.UTF_8)) {
			hash ^= b;
			hash *= 0x01000193;
		}
		return hash;
	}
}
