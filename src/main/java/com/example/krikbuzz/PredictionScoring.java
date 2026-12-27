package com.example.krikbuzz;

import java.util.List;

public final class PredictionScoring {
	private static final List<String> BUCKETS = List.of("0-5", "6-10", "11+");

	private PredictionScoring() {}

	public static String bucketForRuns(long runs) {
		if (runs < 0) throw new IllegalArgumentException("Runs cannot be negative");
		if (runs <= 5) return "0-5";
		if (runs <= 10) return "6-10";
		return "11+";
	}

	public static int points(String prediction, String actual) {
		int predictedIndex = BUCKETS.indexOf(prediction);
		int actualIndex = BUCKETS.indexOf(actual);
		if (predictedIndex < 0 || actualIndex < 0) throw new IllegalArgumentException("Unknown prediction bucket");
		if (predictedIndex == actualIndex) return 10;
		return Math.abs(predictedIndex - actualIndex) == 1 ? 3 : 0;
	}
}
