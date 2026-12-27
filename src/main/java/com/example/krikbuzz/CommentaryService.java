package com.example.krikbuzz;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class CommentaryService {
	private static final int BATCH_SIZE = 20;

	private final JdbcTemplate jdbc;
	private final BallService ballService;
	private final LlmService llmService;
	private final CommentaryCache cache;

	public CommentaryService(
			JdbcTemplate jdbc, BallService ballService, LlmService llmService, CommentaryCache cache) {
		this.jdbc = jdbc;
		this.ballService = ballService;
		this.llmService = llmService;
		this.cache = cache;
	}

	@Scheduled(fixedDelayString = "${app.commentary.poll-delay-ms:15000}")
	public void generatePendingCommentary() {
		List<String> matchIds = jdbc.query("""
				SELECT id FROM matches WHERE status = 'LIVE' ORDER BY id
				""", (rs, rowNum) -> rs.getString("id"));
		for (String matchId : matchIds) generateNextBatch(matchId);
	}

	void generateNextBatch(String matchId) {
		List<CommentaryFacts> upcoming = ballService.previewNextCommentaryFacts(matchId, BATCH_SIZE);
		Map<String, CommentaryFacts> uniqueFacts = new LinkedHashMap<>();
		for (CommentaryFacts facts : upcoming) uniqueFacts.putIfAbsent(facts.hash(), facts);
		Map<String, String> alreadyCached = cache.findAll(uniqueFacts.keySet());
		List<LlmClient.CommentaryInput> missing = uniqueFacts.entrySet().stream()
				.filter(entry -> !alreadyCached.containsKey(entry.getKey()))
				.map(entry -> entry.getValue().toLlmInput())
				.toList();
		if (missing.isEmpty()) return;
		cache.insertMissing(llmService.generateCommentary(missing));
	}

	public List<Map<String, Object>> findSince(String matchId, long since) {
		return cache.findSince(matchId, since);
	}
}
