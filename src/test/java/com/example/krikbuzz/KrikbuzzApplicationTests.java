package com.example.krikbuzz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class KrikbuzzApplicationTests {
	@Test
	void predictionBucketsAwardExactAndAdjacentPoints() {
		assertEquals("0-5", PredictionScoring.bucketForRuns(5));
		assertEquals("6-10", PredictionScoring.bucketForRuns(6));
		assertEquals("11+", PredictionScoring.bucketForRuns(11));
		assertEquals(10, PredictionScoring.points("6-10", "6-10"));
		assertEquals(3, PredictionScoring.points("0-5", "6-10"));
		assertEquals(3, PredictionScoring.points("6-10", "11+"));
		assertEquals(0, PredictionScoring.points("0-5", "11+"));
	}

	@Test
	void chatModerationMatchesBlockedWordsWithoutMatchingSubstrings() {
		ChatModeration moderation = new ChatModeration("spam,scam");

		assertTrue(moderation.isBlocked("That is a SCAM"));
		assertFalse(moderation.isBlocked("scamper"));
	}

	@Test
	void widesAndNoBallsDoNotConsumeLegalBalls() {
		var wide = new ScoringRules.Delivery(ScoringRules.ExtraType.WIDE, 0, 1, false);
		var noBall = new ScoringRules.Delivery(ScoringRules.ExtraType.NO_BALL, 0, 1, false);

		assertFalse(wide.legal());
		assertFalse(noBall.legal());
		assertEquals(1, wide.totalRuns());
		assertEquals(1, noBall.totalRuns());
		assertTrue(new ScoringRules.Delivery(ScoringRules.ExtraType.BYE, 0, 1, false).legal());
		assertThrows(IllegalArgumentException.class,
				() -> new ScoringRules.Delivery(ScoringRules.ExtraType.NO_BALL, 0, 1, true));
	}

	@Test
	void byesAndBattingRunsRotateStrikeAndOverEndRotatesAgain() {
		var single = new ScoringRules.Delivery(ScoringRules.ExtraType.NONE, 1, 0, false);
		var bye = new ScoringRules.Delivery(ScoringRules.ExtraType.BYE, 0, 1, false);
		var runningWide = new ScoringRules.Delivery(ScoringRules.ExtraType.WIDE, 0, 2, false);
		var pair = ScoringRules.afterDelivery(bye, 2, "striker", "partner", "next");
		var widePair = ScoringRules.afterDelivery(runningWide, 2, "striker", "partner", "next");
		var overEnd = ScoringRules.afterDelivery(single, 5, "striker", "partner", "next");

		assertEquals("partner", pair.striker());
		assertEquals("striker", pair.nonStriker());
		assertEquals("partner", widePair.striker());
		assertEquals("striker", widePair.nonStriker());
		assertEquals("striker", overEnd.striker());
		assertEquals("partner", overEnd.nonStriker());
	}

	@Test
	void wicketBringsInNextBatterAndT20InningsEndAtLimitsOrChase() {
		var wicket = new ScoringRules.Delivery(ScoringRules.ExtraType.NONE, 0, 0, true);
		var pair = ScoringRules.afterDelivery(wicket, 3, "out", "partner", "replacement");

		assertEquals("replacement", pair.striker());
		assertTrue(ScoringRules.inningsComplete(120, 0, 100, 1, 0));
		assertTrue(ScoringRules.inningsComplete(30, 10, 100, 1, 0));
		assertTrue(ScoringRules.inningsComplete(30, 2, 101, 2, 100));
		assertFalse(ScoringRules.inningsComplete(119, 0, 100, 1, 0));
		assertFalse(ScoringRules.inningsComplete(30, 2, 100, 2, 100));
	}

	@Test
	void jwtRoundTripPreservesUserAndRole() {
		JwtService jwtService = new JwtService(JsonMapper.builder().build(), "test-secret-with-at-least-32-characters", 24);
		JwtService.Claims claims = jwtService.verify(jwtService.create(7, "fan@example.com", "FAN"));

		assertEquals(7, claims.userId());
		assertEquals("fan@example.com", claims.email());
		assertEquals("FAN", claims.role());
	}

	@Test
	void jwtRejectsTamperedTokens() {
		JwtService jwtService = new JwtService(JsonMapper.builder().build(), "test-secret-with-at-least-32-characters", 24);
		String token = jwtService.create(7, "fan@example.com", "FAN");

		assertThrows(IllegalArgumentException.class, () -> jwtService.verify(token + "x"));
	}
}
