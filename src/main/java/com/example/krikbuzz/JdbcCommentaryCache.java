package com.example.krikbuzz;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCommentaryCache implements CommentaryCache {
	private final JdbcTemplate jdbc;

	public JdbcCommentaryCache(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Map<String, String> findAll(Collection<String> factHashes) {
		if (factHashes.isEmpty()) return Map.of();
		String placeholders = String.join(",", java.util.Collections.nCopies(factHashes.size(), "?"));
		List<Object> parameters = new ArrayList<>(factHashes);
		return jdbc.query("SELECT fact_hash, text FROM commentary_cache WHERE fact_hash IN (" + placeholders + ")",
				rs -> {
					Map<String, String> results = new HashMap<>();
					while (rs.next()) results.put(rs.getString("fact_hash"), rs.getString("text"));
					return results;
				}, parameters.toArray());
	}

	@Override
	public void insertMissing(Map<String, String> commentary) {
		for (Map.Entry<String, String> entry : commentary.entrySet()) {
			jdbc.update("""
					INSERT INTO commentary_cache (fact_hash, text) VALUES (?, ?)
					ON CONFLICT (fact_hash) DO NOTHING
					""", entry.getKey(), entry.getValue());
		}
	}

	@Override
	public String getOrInsertTemplate(CommentaryFacts facts) {
		String hash = facts.hash();
		jdbc.update("""
				INSERT INTO commentary_cache (fact_hash, text) VALUES (?, ?)
				ON CONFLICT (fact_hash) DO NOTHING
				""", hash, facts.template());
		return jdbc.queryForObject(
				"SELECT text FROM commentary_cache WHERE fact_hash = ?", String.class, hash);
	}

	@Override
	public List<Map<String, Object>> findSince(String matchId, long since) {
		List<BallCommentary> balls = jdbc.query("""
				SELECT seq, over_number, ball_number, description, runs, wicket
				FROM balls
				WHERE match_id = ? AND seq > ?
				ORDER BY seq
				""", (rs, rowNum) -> new BallCommentary(
				rs.getLong("seq"), new CommentaryFacts(
						rs.getInt("over_number"), rs.getInt("ball_number"), rs.getString("description"),
						rs.getInt("runs"), rs.getBoolean("wicket"))), matchId, since);
		Map<String, String> cached = findAll(balls.stream().map(ball -> ball.facts().hash()).distinct().toList());
		return balls.stream()
				.filter(ball -> cached.containsKey(ball.facts().hash()))
				.map(ball -> Map.<String, Object>of(
						"seq", ball.seq(), "text", cached.get(ball.facts().hash())))
				.toList();
	}

	private record BallCommentary(long seq, CommentaryFacts facts) {}
}
