package com.example.krikbuzz;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

class FakeLlmClient implements LlmClient {
	String commentaryText = "A delivery is played.";
	String askFunction;
	boolean chatAllowed = true;
	boolean failCommentary;
	boolean failAsk;
	boolean failModeration;
	boolean unavailable;
	final AtomicInteger commentaryCalls = new AtomicInteger();
	final AtomicInteger askCalls = new AtomicInteger();

	@Override
	public Optional<List<GeneratedCommentary>> generateCommentary(List<CommentaryInput> balls) {
		commentaryCalls.incrementAndGet();
		if (failCommentary) throw new IllegalStateException("fake provider failure");
		if (unavailable) return Optional.empty();
		return Optional.of(balls.stream()
				.map(ball -> new GeneratedCommentary(ball.factHash(), commentaryText))
				.toList());
	}

	@Override
	public Optional<String> chooseAskFunction(String question) {
		askCalls.incrementAndGet();
		if (failAsk) throw new IllegalStateException("fake provider failure");
		return unavailable ? Optional.empty() : Optional.ofNullable(askFunction);
	}

	@Override
	public Optional<Boolean> moderateChat(String text) {
		if (failModeration) throw new IllegalStateException("fake provider failure");
		if (unavailable) return Optional.empty();
		return Optional.of(chatAllowed);
	}
}
