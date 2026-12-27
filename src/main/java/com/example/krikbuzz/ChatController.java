package com.example.krikbuzz;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@RestController
public class ChatController {
	private final JdbcTemplate jdbc;
	private final BallService ballService;
	private final ChatModeration moderation;
	private final LlmService llmService;
	private final ChatRateLimiter rateLimiter;
	private final WebSocketHub webSocketHub;

	public ChatController(
			JdbcTemplate jdbc,
			BallService ballService,
			ChatModeration moderation,
			LlmService llmService,
			ChatRateLimiter rateLimiter,
			WebSocketHub webSocketHub) {
		this.jdbc = jdbc;
		this.ballService = ballService;
		this.moderation = moderation;
		this.llmService = llmService;
		this.rateLimiter = rateLimiter;
		this.webSocketHub = webSocketHub;
	}

	@GetMapping("/api/matches/{matchId}/chat")
	public List<Map<String, Object>> recentMessages(
			@PathVariable String matchId,
			@RequestParam(defaultValue = "30") int limit) {
		requireMatch(matchId);
		if (limit < 1 || limit > 100) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 100");
		}
		return jdbc.query("""
				SELECT id, user_id, name, text, created_at
				FROM (
					SELECT c.id, c.user_id, u.name, c.text, c.created_at
					FROM chat_messages c JOIN users u ON u.id = c.user_id
					WHERE c.match_id = ?
					ORDER BY c.id DESC LIMIT ?
				) recent
				ORDER BY id
				""", (rs, rowNum) -> chatMessage(
				rs.getLong("id"), rs.getLong("user_id"), rs.getString("name"),
				rs.getString("text"), rs.getTimestamp("created_at").toInstant()),
				matchId, limit);
	}

	@PostMapping("/api/matches/{matchId}/chat")
	@Transactional
	public Map<String, Object> postMessage(
			@PathVariable String matchId,
			@Valid @RequestBody ChatRequest request,
			@AuthenticationPrincipal JwtService.Claims user) {
		requireMatch(matchId);
		String text = request.text().trim();
		if (moderation.isBlocked(text)) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Message contains blocked language");
		}
		rateLimiter.checkAndRecord(user.userId());
		if (!llmService.isChatAllowed(text)) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Message was rejected by chat moderation");
		}
		String name = jdbc.queryForObject("SELECT name FROM users WHERE id = ?", String.class, user.userId());
		Instant createdAt = Instant.now();
		Long id = jdbc.queryForObject("""
				INSERT INTO chat_messages (user_id, match_id, text, created_at)
				VALUES (?, ?, ?, ?)
				RETURNING id
				""", Long.class, user.userId(), matchId, text, Timestamp.from(createdAt));
		Map<String, Object> message = chatMessage(id, user.userId(), name, text, createdAt);
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				webSocketHub.publishEvent(matchId, message);
			}
		});
		return message;
	}

	private Map<String, Object> chatMessage(long id, long userId, String name, String text, Instant createdAt) {
		return Map.of(
				"type", "chat",
				"id", id,
				"userId", userId,
				"name", name,
				"text", text,
				"createdAt", createdAt.toString());
	}

	private void requireMatch(String matchId) {
		if (!ballService.matchExists(matchId)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Match not found");
		}
	}

	public record ChatRequest(@NotBlank @Size(max = 500) String text) {}
}
