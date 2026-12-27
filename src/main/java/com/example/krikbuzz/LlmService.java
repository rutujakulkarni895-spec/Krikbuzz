package com.example.krikbuzz;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class LlmService {
	private static final Logger logger = LoggerFactory.getLogger(LlmService.class);
	private static final Set<String> SUPPORTED_ASK_FUNCTIONS = Set.of("get_current_score", "get_last_ball");

	private final LlmClient client;

	public LlmService(LlmClient client) {
		this.client = client;
	}

	public Map<String, String> generateCommentary(List<LlmClient.CommentaryInput> balls) {
		Map<String, String> generated = new HashMap<>();
		try {
			Optional<List<LlmClient.GeneratedCommentary>> response = client.generateCommentary(balls);
			if (response.isPresent()) {
				for (LlmClient.GeneratedCommentary line : response.get()) {
					if (line.text() != null && !line.text().isBlank()
							&& line.text().length() <= 180
							&& line.text().chars().noneMatch(Character::isISOControl)
							&& !line.text().matches(".*\\d.*")
							&& balls.stream().anyMatch(ball -> ball.factHash().equals(line.factHash()))) {
						generated.put(line.factHash(), line.text().trim());
					}
				}
			}
		} catch (RuntimeException exception) {
			logger.warn("Gemini commentary unavailable; using delivery-based commentary: {}", exception.getMessage());
		}
		for (LlmClient.CommentaryInput ball : balls) {
			generated.putIfAbsent(ball.factHash(), templateCommentary(ball));
		}
		return generated;
	}

	public String chooseAskFunction(String question) {
		String commonFunction = chooseCommonAskFunction(question);
		if (commonFunction != null) return commonFunction;
		try {
			return client.chooseAskFunction(question)
					.filter(SUPPORTED_ASK_FUNCTIONS::contains)
					.orElse(null);
		} catch (RuntimeException exception) {
			logger.warn("Gemini Ask selection unavailable; refusing unsupported question: {}", exception.getMessage());
			return null;
		}
	}

	public boolean isChatAllowed(String text) {
		try {
			Optional<Boolean> allowed = client.moderateChat(text);
			if (allowed.isPresent()) return allowed.get();
		} catch (RuntimeException exception) {
			logger.warn("Gemini moderation unavailable; allowing message after blocklist check: {}", exception.getMessage());
		}
		return true;
	}

	private String chooseCommonAskFunction(String question) {
		String normalized = question.toLowerCase(Locale.ROOT);
		if (normalized.matches(".*\\b(score|scores|runs|wickets|overs|run rate|target|innings|chase|chasing)\\b.*")
				|| normalized.matches(".*\\bhow many (runs|wickets|overs)\\b.*")
				|| normalized.matches(".*\\bhow is the (match|game) going\\b.*")) {
			return "get_current_score";
		}
		if (normalized.matches(".*\\b(?:(last|previous) (ball|delivery)|most recent (ball|delivery))\\b.*")) {
			return "get_last_ball";
		}
		return null;
	}

	private String templateCommentary(LlmClient.CommentaryInput ball) {
		return new CommentaryFacts(ball.over(), ball.ball(), ball.description(), ball.runs(), ball.wicket()).template();
	}
}
