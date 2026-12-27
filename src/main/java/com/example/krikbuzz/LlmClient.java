package com.example.krikbuzz;

import java.util.List;
import java.util.Optional;

public interface LlmClient {
	Optional<List<GeneratedCommentary>> generateCommentary(List<CommentaryInput> balls);

	Optional<String> chooseAskFunction(String question);

	Optional<Boolean> moderateChat(String text);

	record CommentaryInput(
			String factHash, int over, int ball, String description, int runs, boolean wicket) {}

	record GeneratedCommentary(String factHash, String text) {}
}
