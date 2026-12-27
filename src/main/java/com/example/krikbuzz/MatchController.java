package com.example.krikbuzz;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MatchController {
	private final JdbcTemplate jdbc;
	private final BallService ballService;
	private final CommentaryService commentaryService;

	public MatchController(JdbcTemplate jdbc, BallService ballService, CommentaryService commentaryService) {
		this.jdbc = jdbc;
		this.ballService = ballService;
		this.commentaryService = commentaryService;
	}

	@GetMapping("/api/health")
	public Map<String, String> health() {
		return Map.of("status", "ok");
	}

	@GetMapping("/api/matches")
	public List<Map<String, Object>> matches() {
		return jdbc.query("SELECT id FROM matches ORDER BY id",
				(rs, rowNum) -> ballService.matchSummary(rs.getString("id")));
	}

	@GetMapping("/api/matches/{matchId}/balls")
	public Map<String, Object> balls(@PathVariable String matchId, @RequestParam(defaultValue = "0") long since) {
		requireMatch(matchId);
		if (since < 0) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "since must be zero or greater");
		}
		return Map.of("balls", ballService.findSince(matchId, since));
	}

	@GetMapping("/api/matches/{matchId}/innings-summary")
	public Map<String, Object> inningsSummary(@PathVariable String matchId) {
		requireMatch(matchId);
		return ballService.inningsSummary(matchId);
	}

	@GetMapping("/api/matches/{matchId}/commentary")
	public Map<String, Object> commentary(
			@PathVariable String matchId,
			@RequestParam(defaultValue = "0") long since) {
		requireMatch(matchId);
		if (since < 0) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "since must be zero or greater");
		}
		return Map.of("commentary", commentaryService.findSince(matchId, since));
	}

	@PostMapping("/api/matches/{matchId}/simulate")
	public Map<String, Object> simulate(@PathVariable String matchId) {
		requireMatch(matchId);
		return ballService.bowl(matchId);
	}

	private void requireMatch(String matchId) {
		if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM matches WHERE id = ?)", Boolean.class, matchId))) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Match not found");
		}
	}
}
