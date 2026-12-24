package com.docqa.ai;

import java.util.ArrayList;
import java.util.List;

public class FakeChatClient implements ChatClient {

	public static final String FAILURE = "Chat call failed: fake outage";

	private final List<String> userMessages = new ArrayList<>();
	private String scriptedReply;
	private boolean failing;

	@Override
	public synchronized String complete(String systemMessage, String userMessage) {
		userMessages.add(userMessage);
		if (failing) {
			throw new AiUnavailableException(FAILURE);
		}
		if (scriptedReply != null) {
			return scriptedReply;
		}
		return firstLineOfSourceOne(userMessage) + " [1]";
	}

	public synchronized void replyWith(String reply) {
		scriptedReply = reply;
	}

	public synchronized void failAlways() {
		failing = true;
	}

	public synchronized List<String> userMessages() {
		return List.copyOf(userMessages);
	}

	public synchronized void reset() {
		userMessages.clear();
		scriptedReply = null;
		failing = false;
	}

	private static String firstLineOfSourceOne(String userMessage) {
		List<String> lines = userMessage.lines().toList();
		for (int i = 0; i < lines.size() - 1; i++) {
			if (lines.get(i).startsWith("[1] (")) {
				return lines.get(i + 1);
			}
		}
		return "NOT_FOUND";
	}
}
