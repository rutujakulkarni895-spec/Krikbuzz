package com.example.krikbuzz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class LlmServiceTests {
	@Test
	void commentaryRejectsNumbersAndFallsBackOnProviderErrors() {
		FakeLlmClient fake = new FakeLlmClient();
		LlmService service = new LlmService(fake);
		var ball = new LlmClient.CommentaryInput("fact-7", 2, 1, "FOUR!", 4, false);

		fake.commentaryText = "That makes the score 42.";
		assertEquals("The ball reaches the boundary.", service.generateCommentary(List.of(ball)).get("fact-7"));

		fake.failCommentary = true;
		assertEquals("The ball reaches the boundary.", service.generateCommentary(List.of(ball)).get("fact-7"));
	}

	@Test
	void askOnlyAcceptsSupportedFixedFunctionsAndModerationIsObservable() {
		FakeLlmClient fake = new FakeLlmClient();
		LlmService service = new LlmService(fake);

		assertEquals("get_current_score", service.chooseAskFunction("What is the current score?"));
		assertNull(service.chooseAskFunction("Who will win the match?"));
		assertEquals(1, fake.askCalls.get());
		assertEquals(0, fake.commentaryCalls.get());

		fake.askFunction = "get_last_ball";
		assertEquals("get_last_ball", service.chooseAskFunction("Summarize the previous play"));
		fake.askFunction = "invent_a_statistic";
		assertNull(service.chooseAskFunction("Give me a prediction"));

		fake.chatAllowed = false;
		assertFalse(service.isChatAllowed("moderated message"));
	}

	@Test
	void missingProviderUsesDeliveryAndSupportedQuestionFallbacks() {
		FakeLlmClient fake = new FakeLlmClient();
		fake.unavailable = true;
		LlmService service = new LlmService(fake);
		var ball = new LlmClient.CommentaryInput("fact-3", 1, 3, "Dot ball", 0, false);

		assertEquals("A dot ball.", service.generateCommentary(List.of(ball)).get("fact-3"));
		assertEquals("get_current_score", service.chooseAskFunction("Show the score"));
		assertEquals(0, fake.askCalls.get());
		assertTrue(service.isChatAllowed("ordinary message"));
	}

	@Test
	void askSelectionFailureRefusesQuestion() {
		FakeLlmClient fake = new FakeLlmClient();
		fake.failAsk = true;

		assertNull(new LlmService(fake).chooseAskFunction("Summarize the previous play"));
	}

	@Test
	void chatModerationFallsBackWhenTheProviderFails() {
		FakeLlmClient fake = new FakeLlmClient();
		fake.failModeration = true;

		assertTrue(new LlmService(fake).isChatAllowed("ordinary message"));
	}
}
