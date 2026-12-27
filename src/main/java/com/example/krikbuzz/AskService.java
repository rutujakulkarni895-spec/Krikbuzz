package com.example.krikbuzz;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AskService {
	private final BallService ballService;
	private final LlmService llmService;

	public AskService(BallService ballService, LlmService llmService) {
		this.ballService = ballService;
		this.llmService = llmService;
	}

	public String answer(String matchId, String question) {
		if (!ballService.matchExists(matchId)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Match not found");
		}
		String function = llmService.chooseAskFunction(question);
		if (function == null) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "That question cannot be answered from match data");
		}
		Map<String, Object> summary = ballService.matchSummary(matchId);
		if (function.equals("get_current_score")) {
			String answer = "Innings %s: %s/%s in %s overs (run rate %s)"
					.formatted(summary.get("innings"), summary.get("runs"), summary.get("wickets"),
							summary.get("overs"), summary.get("runRate"));
			if (((Number) summary.get("target")).longValue() > 0) {
				answer += ", target %s".formatted(summary.get("target"));
			}
			return answer + ".";
		}
		long latestSeq = ((Number) summary.get("latestSeq")).longValue();
		List<Map<String, Object>> lastBalls = latestSeq == 0
				? List.of()
				: ballService.findSince(matchId, latestSeq - 1, 1);
		if (lastBalls.isEmpty()) return "No delivery has been recorded yet.";
		Map<String, Object> ball = lastBalls.get(0);
		return "%s (%s run%s).".formatted(
				ball.get("description"), ball.get("runs"),
				((Number) ball.get("runs")).intValue() == 1 ? "" : "s");
	}
}
