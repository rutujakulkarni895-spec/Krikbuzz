package com.example.krikbuzz;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;

@RestController
public class PredictionController {
	private final JdbcTemplate jdbc;
	private final BallService ballService;
	private final PredictionService predictionService;

	public PredictionController(JdbcTemplate jdbc, BallService ballService, PredictionService predictionService) {
		this.jdbc = jdbc;
		this.ballService = ballService;
		this.predictionService = predictionService;
	}

	@PostMapping("/api/matches/{matchId}/predictions")
	@Transactional
	public Map<String, Object> predict(
			@PathVariable String matchId,
			@Valid @RequestBody PredictionRequest request,
			@AuthenticationPrincipal JwtService.Claims user) {
		lockMatch(matchId);
		Map<String, Object> match = ballService.matchSummary(matchId);
		int currentCycle = ((Number) match.get("cycle")).intValue();
		int currentInnings = ((Number) match.get("innings")).intValue();
		int nextOver = ((Number) match.get("nextPredictionOver")).intValue();
		if (nextOver == 0 || request.innings() != currentInnings
				|| request.over() != nextOver) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "That over is no longer the next open over");
		}
		if (ballHasStarted(matchId, currentCycle, currentInnings, nextOver)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Predictions lock when the over starts");
		}
		try {
			return predictionService.save(user.userId(), matchId, currentCycle, currentInnings, nextOver, request.bucket());
		} catch (DuplicateKeyException exception) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "You already predicted this over");
		}
	}

	@GetMapping("/api/matches/{matchId}/leaderboard")
	public List<Map<String, Object>> leaderboard(@PathVariable String matchId) {
		requireMatch(matchId);
		return predictionService.leaderboard(matchId);
	}

	private void lockMatch(String matchId) {
		try {
			jdbc.queryForObject("SELECT id FROM matches WHERE id = ? FOR UPDATE", String.class, matchId);
		} catch (org.springframework.dao.EmptyResultDataAccessException exception) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Match not found");
		}
	}

	private boolean ballHasStarted(String matchId, int cycle, int innings, int over) {
		return Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS (SELECT 1 FROM balls
				               WHERE match_id = ? AND cycle = ? AND innings = ? AND over_number = ?)
				""", Boolean.class, matchId, cycle, innings, over));
	}

	private void requireMatch(String matchId) {
		if (!ballService.matchExists(matchId)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Match not found");
		}
	}

	public record PredictionRequest(
			@NotNull @Min(1) @Max(2) Integer innings,
			@NotNull @Min(1) @Max(20) Integer over,
			@NotBlank @Pattern(regexp = "^(0-5|6-10|11\\+)$") String bucket) {}
}
