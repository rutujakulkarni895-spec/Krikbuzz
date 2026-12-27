package com.example.krikbuzz;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PredictionService {
	private final JdbcTemplate jdbc;

	public PredictionService(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public Map<String, Object> save(long userId, String matchId, int cycle, int innings, int over, String bucket) {
		Long id = jdbc.queryForObject("""
				INSERT INTO predictions (user_id, match_id, cycle, innings, over_number, bucket)
				VALUES (?, ?, ?, ?, ?, ?)
				RETURNING id
				""", Long.class, userId, matchId, cycle, innings, over, bucket);
		return Map.of(
				"id", id,
				"matchId", matchId,
				"cycle", cycle,
				"innings", innings,
				"over", over,
				"bucket", bucket,
				"points", 0);
	}

	@Transactional
	public boolean scoreOver(String matchId, int cycle, int innings, int over) {
		Long runs = jdbc.queryForObject("""
				SELECT COALESCE(SUM(runs), 0)
				FROM balls WHERE match_id = ? AND cycle = ? AND innings = ? AND over_number = ?
				""", Long.class, matchId, cycle, innings, over);
		String actualBucket = PredictionScoring.bucketForRuns(runs == null ? 0 : runs);
		List<PredictionRow> pending = jdbc.query("""
				SELECT id, bucket FROM predictions
				WHERE match_id = ? AND cycle = ? AND innings = ? AND over_number = ? AND resolved_at IS NULL
				""", (rs, rowNum) -> new PredictionRow(rs.getLong("id"), rs.getString("bucket")),
				matchId, cycle, innings, over);
		for (PredictionRow prediction : pending) {
			jdbc.update("UPDATE predictions SET points = ?, resolved_at = now() WHERE id = ? AND resolved_at IS NULL",
					PredictionScoring.points(prediction.bucket(), actualBucket), prediction.id());
		}
		return !pending.isEmpty();
	}

	public List<Map<String, Object>> leaderboard(String matchId) {
		return jdbc.query("""
				SELECT DENSE_RANK() OVER (ORDER BY SUM(p.points) DESC) AS position,
				       u.id AS user_id, u.name, SUM(p.points) AS points
				FROM predictions p
				JOIN users u ON u.id = p.user_id
				WHERE p.match_id = ?
				GROUP BY u.id, u.name
				ORDER BY points DESC, u.name ASC
				""", (rs, rowNum) -> Map.of(
				"rank", rs.getLong("position"),
				"userId", rs.getLong("user_id"),
				"name", rs.getString("name"),
				"points", rs.getLong("points")), matchId);
	}

	private record PredictionRow(long id, String bucket) {}
}
