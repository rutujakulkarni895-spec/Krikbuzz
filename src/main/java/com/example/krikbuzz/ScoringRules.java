package com.example.krikbuzz;

import java.util.Objects;

public final class ScoringRules {
	private ScoringRules() {}

	public enum ExtraType {
		NONE, WIDE, NO_BALL, BYE
	}

	public record Delivery(ExtraType extraType, int batterRuns, int extras, boolean wicket) {
		public Delivery {
			Objects.requireNonNull(extraType, "extraType");
			if (batterRuns < 0 || batterRuns > 6 || extras < 0) {
				throw new IllegalArgumentException("Runs must be nonnegative and batter runs cannot exceed six");
			}
			switch (extraType) {
				case NONE -> {
					if (extras != 0) throw new IllegalArgumentException("A normal delivery cannot have extras");
				}
				case WIDE -> {
					if (batterRuns != 0 || extras < 1 || wicket) {
						throw new IllegalArgumentException("A wide must add at least one extra and cannot dismiss the striker");
					}
				}
				case NO_BALL -> {
					if (extras < 1 || wicket) {
						throw new IllegalArgumentException("A no-ball must add at least one extra and cannot dismiss the striker");
					}
				}
				case BYE -> {
					if (batterRuns != 0 || extras < 1 || wicket) {
						throw new IllegalArgumentException("Byes must be extra runs and cannot dismiss the striker");
					}
				}
			}
		}

		public boolean legal() {
			return extraType != ExtraType.WIDE && extraType != ExtraType.NO_BALL;
		}

		public int totalRuns() {
			return batterRuns + extras;
		}

		private int runsForStrikeRotation() {
			return switch (extraType) {
				case WIDE -> Math.max(0, extras - 1);
				case NO_BALL -> batterRuns;
				case BYE -> extras;
				case NONE -> batterRuns;
			};
		}
	}

	public record BattingPair(String striker, String nonStriker) {}

	public static BattingPair afterDelivery(
			Delivery delivery, int legalBallsBefore, String striker, String nonStriker, String nextBatter) {
		Objects.requireNonNull(delivery, "delivery");
		BattingPair pair = new BattingPair(striker, nonStriker);
		if (delivery.wicket()) {
			pair = new BattingPair(nextBatter, nonStriker);
		} else if (delivery.runsForStrikeRotation() % 2 != 0) {
			pair = new BattingPair(nonStriker, striker);
		}
		if (delivery.legal() && (legalBallsBefore + 1) % 6 == 0) {
			pair = new BattingPair(pair.nonStriker(), pair.striker());
		}
		return pair;
	}

	public static boolean inningsComplete(int legalBalls, int wickets, long runs, int innings, long firstInningsRuns) {
		return legalBalls >= 120 || wickets >= 10 || (innings == 2 && runs > firstInningsRuns);
	}
}
