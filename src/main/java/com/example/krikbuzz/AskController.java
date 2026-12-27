package com.example.krikbuzz;

import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AskController {
	private final AskService askService;
	private final AskRateLimiter askRateLimiter;

	public AskController(AskService askService, AskRateLimiter askRateLimiter) {
		this.askService = askService;
		this.askRateLimiter = askRateLimiter;
	}

	@PostMapping("/api/matches/{matchId}/ask")
	public Map<String, String> ask(
			@PathVariable String matchId,
			@Valid @RequestBody AskRequest request,
			@AuthenticationPrincipal JwtService.Claims user) {
		askRateLimiter.checkAndRecord(user.userId());
		return Map.of("answer", askService.answer(matchId, request.question().trim()));
	}

	public record AskRequest(@NotBlank @Size(max = 1000) String question) {}
}
