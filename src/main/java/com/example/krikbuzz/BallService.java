package com.example.krikbuzz;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class BallService {
	private static final String[] BATTERS = {
			"A. Singh", "J. Patel", "S. Rao", "K. Mehta", "D. Shah", "R. Kumar",
			"N. Gill", "V. Iyer", "H. Das", "P. Nair", "M. Bose"
	};
	private static final String[] BOWLERS = {"M. Khan", "R. Das", "T. Ali", "S. Roy"};
	private static final int[] BATTER_RUNS = {0, 1, 1, 2, 4, 0, 1, 6, 0, 3};

	private final JdbcTemplate jdbc;
	private final WebSocketHub webSocketHub;
	private final PredictionService predictionService;
	private final CommentaryCache commentaryCache;
	private final ConcurrentHashMap<String, ReentrantLock> matchLocks = new ConcurrentHashMap<>();

	public BallService(
			JdbcTemplate jdbc,
			WebSocketHub webSocketHub,
			PredictionService predictionService,
			CommentaryCache commentaryCache) {
		this.jdbc = jdbc;
		this.webSocketHub = webSocketHub;
		this.predictionService = predictionService;
		this.commentaryCache = commentaryCache;
	}

	@Transactional
	public Map<String, Object> bowl(String matchId) {
		ReentrantLock matchLock = matchLocks.computeIfAbsent(matchId, ignored -> new ReentrantLock());
		matchLock.lock();
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				matchLock.unlock();
			}
		});
		jdbc.queryForObject("SELECT id FROM matches WHERE id = ? FOR UPDATE", String.class, matchId);
		long seq = nextSeq(matchId);
		InningsState state = inningsState(matchId, seq - 1);
		long cycleDeliveryIndex = nextCycleDeliveryIndex(matchId, state.cycle());
		int overNumber = state.legalBalls() / 6 + 1;
		int ballNumber = state.legalBalls() % 6 + 1;
		ScoringRules.Delivery delivery = plannedDelivery(cycleDeliveryIndex);
		int wickets = state.wickets() + (delivery.wicket() ? 1 : 0);
		long runs = state.runs() + delivery.totalRuns();
		int legalBallsAfter = state.legalBalls() + (delivery.legal() ? 1 : 0);
		ScoringRules.BattingPair pair = ScoringRules.afterDelivery(
				delivery, state.legalBalls(), state.striker(), state.nonStriker(),
				delivery.wicket() ? BATTERS[Math.min(state.wickets() + 2, BATTERS.length - 1)] : state.striker());
		String bowler = BOWLERS[(int) ((cycleDeliveryIndex - 1) / 30 % BOWLERS.length)];
		String description = describe(delivery);
		CommentaryFacts commentaryFacts =
				new CommentaryFacts(overNumber, ballNumber, description, delivery.totalRuns(), delivery.wicket());
		String commentary = commentaryCache.getOrInsertTemplate(commentaryFacts);
		Instant createdAt = Instant.now();

		jdbc.update("""
				INSERT INTO balls
					(match_id, seq, innings, over_number, ball_number, batter, non_striker, bowler,
					runs, batter_runs, extras, extra_type, legal_delivery, wicket, description, cycle,
					next_striker, next_non_striker, created_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", matchId, seq, state.innings(), overNumber, ballNumber, state.striker(), state.nonStriker(),
				bowler, delivery.totalRuns(), delivery.batterRuns(), delivery.extras(), delivery.extraType().name(),
				delivery.legal(), delivery.wicket(), description, state.cycle(), pair.striker(), pair.nonStriker(),
				Timestamp.from(createdAt));

		boolean inningsFinished = ScoringRules.inningsComplete(
				legalBallsAfter, wickets, runs, state.innings(), state.firstInningsRuns());
		boolean overFinished = (delivery.legal() && legalBallsAfter % 6 == 0) || inningsFinished;
		boolean leaderboardUpdated = overFinished
				&& predictionService.scoreOver(matchId, state.cycle(), state.innings(), overNumber);
		InningsState nextState = inningsState(matchId, seq);
		int nextPredictionOver = nextPredictionOver(matchId, nextState);
		Map<String, Object> ball = Map.ofEntries(
				Map.entry("type", "ball"),
				Map.entry("seq", seq),
				Map.entry("innings", state.innings()),
				Map.entry("cycle", state.cycle()),
				Map.entry("over", overNumber),
				Map.entry("ball", ballNumber),
				Map.entry("legal", delivery.legal()),
				Map.entry("batter", state.striker()),
				Map.entry("nonStriker", state.nonStriker()),
				Map.entry("nextStriker", pair.striker()),
				Map.entry("nextNonStriker", pair.nonStriker()),
				Map.entry("bowler", bowler),
				Map.entry("runs", delivery.totalRuns()),
				Map.entry("batterRuns", delivery.batterRuns()),
				Map.entry("extras", delivery.extras()),
				Map.entry("extraType", delivery.extraType().name()),
				Map.entry("wicket", delivery.wicket()),
				Map.entry("description", description),
				Map.entry("commentary", commentary),
				Map.entry("score", runs),
				Map.entry("wickets", wickets),
				Map.entry("overs", legalBallsAfter / 6 + "." + legalBallsAfter % 6),
				Map.entry("runRate", runRate(runs, legalBallsAfter)),
				Map.entry("target", state.innings() == 2 ? state.firstInningsRuns() + 1 : 0),
				Map.entry("nextPredictionCycle", nextState.cycle()),
				Map.entry("nextPredictionInnings", nextState.innings()),
				Map.entry("nextPredictionOver", nextPredictionOver),
				Map.entry("createdAt", createdAt.toString()));

		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				webSocketHub.publish(matchId, ball);
				if (leaderboardUpdated) {
					webSocketHub.publishEvent(matchId, Map.of(
							"type", "leaderboard",
							"entries", predictionService.leaderboard(matchId)));
				}
			}
		});
		return ball;
	}

	public boolean matchExists(String matchId) {
		return Boolean.TRUE.equals(jdbc.queryForObject(
				"SELECT EXISTS(SELECT 1 FROM matches WHERE id = ?)", Boolean.class, matchId));
	}

	public List<Map<String, Object>> findSince(String matchId, long since) {
		return findSince(matchId, since, Integer.MAX_VALUE);
	}

	public List<Map<String, Object>> findSince(String matchId, long since, int limit) {
		List<Map<String, Object>> balls = jdbc.query("""
				WITH innings_balls AS (
					SELECT b.*,
					       SUM(runs) OVER (PARTITION BY match_id, cycle, innings ORDER BY seq) AS score,
					       SUM(CASE WHEN wicket THEN 1 ELSE 0 END)
					           OVER (PARTITION BY match_id, cycle, innings ORDER BY seq) AS wickets,
					       SUM(CASE WHEN legal_delivery THEN 1 ELSE 0 END)
					           OVER (PARTITION BY match_id, cycle, innings ORDER BY seq) AS legal_balls
					FROM balls b WHERE match_id = ?
				)
				SELECT seq, innings, over_number AS "over", ball_number AS ball, batter, non_striker,
				       bowler, runs, batter_runs, extras, extra_type, legal_delivery, wicket,
				       description, cycle, next_striker, next_non_striker, created_at,
				       score, wickets, legal_balls,
				       CASE WHEN innings = 2 THEN COALESCE((
				           SELECT SUM(first_innings.runs) FROM balls first_innings
				           WHERE first_innings.match_id = innings_balls.match_id
				             AND first_innings.cycle = innings_balls.cycle AND first_innings.innings = 1
				       ), 0) + 1 ELSE 0 END AS target
				FROM innings_balls WHERE match_id = ? AND seq > ? ORDER BY seq LIMIT ?
				""", (rs, rowNum) -> Map.ofEntries(
				Map.entry("type", "ball"),
				Map.entry("seq", rs.getLong("seq")),
				Map.entry("innings", rs.getInt("innings")),
				Map.entry("over", rs.getInt("over")),
				Map.entry("ball", rs.getInt("ball")),
				Map.entry("batter", rs.getString("batter")),
				Map.entry("nonStriker", rs.getString("non_striker")),
				Map.entry("bowler", rs.getString("bowler")),
				Map.entry("runs", rs.getInt("runs")),
				Map.entry("batterRuns", rs.getInt("batter_runs")),
				Map.entry("extras", rs.getInt("extras")),
				Map.entry("extraType", rs.getString("extra_type")),
				Map.entry("legal", rs.getBoolean("legal_delivery")),
				Map.entry("wicket", rs.getBoolean("wicket")),
				Map.entry("description", rs.getString("description")),
				Map.entry("cycle", rs.getInt("cycle")),
				Map.entry("nextStriker", rs.getString("next_striker")),
				Map.entry("nextNonStriker", rs.getString("next_non_striker")),
				Map.entry("score", rs.getLong("score")),
				Map.entry("wickets", rs.getInt("wickets")),
				Map.entry("overs", rs.getInt("legal_balls") / 6 + "." + rs.getInt("legal_balls") % 6),
				Map.entry("runRate", runRate(rs.getLong("score"), rs.getInt("legal_balls"))),
				Map.entry("target", rs.getLong("target")),
				Map.entry("createdAt", rs.getTimestamp("created_at").toInstant().toString())),
				matchId, matchId, since, limit);
		List<CommentaryFacts> facts = balls.stream()
				.map(ball -> commentaryFacts(ball))
				.toList();
		Map<String, String> cached = commentaryCache.findAll(facts.stream().map(CommentaryFacts::hash).distinct().toList());
		List<Map<String, Object>> enriched = new ArrayList<>(balls.size());
		for (int index = 0; index < balls.size(); index++) {
			Map<String, Object> ball = new LinkedHashMap<>(balls.get(index));
			CommentaryFacts fact = facts.get(index);
			ball.put("commentary", cached.getOrDefault(fact.hash(), fact.template()));
			enriched.add(ball);
		}
		return enriched;
	}

	public List<CommentaryFacts> previewNextCommentaryFacts(String matchId, int count) {
		if (count < 1 || count > 20) throw new IllegalArgumentException("Preview count must be between 1 and 20");
		long latestSeq = nextSeq(matchId) - 1;
		InningsState state = inningsState(matchId, latestSeq);
		long cycleDeliveryIndex = nextCycleDeliveryIndex(matchId, state.cycle());
		List<CommentaryFacts> preview = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			int overNumber = state.legalBalls() / 6 + 1;
			int ballNumber = state.legalBalls() % 6 + 1;
			ScoringRules.Delivery delivery = plannedDelivery(cycleDeliveryIndex);
			preview.add(new CommentaryFacts(
					overNumber, ballNumber, describe(delivery), delivery.totalRuns(), delivery.wicket()));

			int wickets = state.wickets() + (delivery.wicket() ? 1 : 0);
			long runs = state.runs() + delivery.totalRuns();
			int legalBallsAfter = state.legalBalls() + (delivery.legal() ? 1 : 0);
			ScoringRules.BattingPair pair = ScoringRules.afterDelivery(
					delivery, state.legalBalls(), state.striker(), state.nonStriker(),
					delivery.wicket() ? BATTERS[Math.min(state.wickets() + 2, BATTERS.length - 1)] : state.striker());
			if (ScoringRules.inningsComplete(
					legalBallsAfter, wickets, runs, state.innings(), state.firstInningsRuns())) {
				if (state.innings() == 1) {
					state = new InningsState(state.cycle(), 2, 0, 0, 0, BATTERS[0], BATTERS[1], runs);
				} else {
					state = new InningsState(state.cycle() + 1, 1, 0, 0, 0, BATTERS[0], BATTERS[1], 0);
					cycleDeliveryIndex = 0;
				}
			} else {
				state = new InningsState(state.cycle(), state.innings(), legalBallsAfter, wickets, runs,
						pair.striker(), pair.nonStriker(), state.firstInningsRuns());
			}
			cycleDeliveryIndex++;
		}
		return preview;
	}

	private CommentaryFacts commentaryFacts(Map<String, Object> ball) {
		return new CommentaryFacts(
				((Number) ball.get("over")).intValue(),
				((Number) ball.get("ball")).intValue(),
				(String) ball.get("description"),
				((Number) ball.get("runs")).intValue(),
				(Boolean) ball.get("wicket"));
	}

	public Map<String, Object> matchSummary(String matchId) {
		long latestSeq = nextSeq(matchId) - 1;
		InningsState state = inningsState(matchId, latestSeq);
		Map<String, Object> match = jdbc.queryForMap(
				"SELECT home_team, away_team, status FROM matches WHERE id = ?", matchId);
		return Map.ofEntries(
				Map.entry("id", matchId),
				Map.entry("homeTeam", match.get("home_team")),
				Map.entry("awayTeam", match.get("away_team")),
				Map.entry("status", match.get("status")),
				Map.entry("cycle", state.cycle()),
				Map.entry("innings", state.innings()),
				Map.entry("runs", state.runs()),
				Map.entry("wickets", state.wickets()),
				Map.entry("overs", state.legalBalls() / 6 + "." + state.legalBalls() % 6),
				Map.entry("legalBalls", state.legalBalls()),
				Map.entry("latestSeq", latestSeq),
				Map.entry("striker", state.striker()),
				Map.entry("nonStriker", state.nonStriker()),
				Map.entry("runRate", runRate(state.runs(), state.legalBalls())),
				Map.entry("target", state.innings() == 2 ? state.firstInningsRuns() + 1 : 0),
				Map.entry("nextPredictionCycle", state.cycle()),
				Map.entry("nextPredictionInnings", state.innings()),
				Map.entry("nextPredictionOver", nextPredictionOver(matchId, state)));
	}

	public Map<String, Object> inningsSummary(String matchId) {
		List<Map<String, Object>> latestBalls = jdbc.queryForList("""
				SELECT cycle, innings FROM balls WHERE match_id = ? ORDER BY seq DESC LIMIT 1
				""", matchId);
		int cycle = latestBalls.isEmpty() ? 0 : ((Number) latestBalls.getFirst().get("cycle")).intValue();
		int innings = latestBalls.isEmpty() ? 1 : ((Number) latestBalls.getFirst().get("innings")).intValue();
		InningsTotals totals = totals(matchId, cycle, innings);
		int foursAndSixes[] = jdbc.queryForObject("""
				SELECT COALESCE(SUM(CASE WHEN batter_runs = 4 THEN 1 ELSE 0 END), 0) AS fours,
				       COALESCE(SUM(CASE WHEN batter_runs = 6 THEN 1 ELSE 0 END), 0) AS sixes
				FROM balls WHERE match_id = ? AND cycle = ? AND innings = ?
				""", (rs, rowNum) -> new int[] {rs.getInt("fours"), rs.getInt("sixes")},
				matchId, cycle, innings);
		List<Map<String, Object>> topDeliveries = jdbc.queryForList("""
				SELECT runs, batter, over_number, ball_number
				FROM balls WHERE match_id = ? AND cycle = ? AND innings = ?
				ORDER BY runs DESC, seq ASC LIMIT 1
				""", matchId, cycle, innings);

		String topDelivery = topDeliveries.isEmpty()
				? "No delivery has been bowled yet"
				: topDeliveries.getFirst().get("runs") + " runs by " + topDeliveries.getFirst().get("batter")
						+ " at " + topDeliveries.getFirst().get("over_number") + "."
						+ topDeliveries.getFirst().get("ball_number");
		String boundaries = foursAndSixes[0] + " fours, " + foursAndSixes[1] + " sixes";
		if (foursAndSixes[0] == 0 && foursAndSixes[1] == 0) boundaries = "No boundaries yet";
		String wickets = totals.wickets() == 0 ? "No wickets lost yet" : totals.wickets() + " wickets lost";

		return Map.of(
				"cycle", cycle,
				"innings", innings,
				"runs", totals.runs(),
				"wickets", totals.wickets(),
				"overs", totals.legalBalls() / 6 + "." + totals.legalBalls() % 6,
				"highlights", List.of(
						Map.of("label", "Top-scoring delivery", "value", topDelivery),
						Map.of("label", "Boundaries", "value", boundaries),
						Map.of("label", "Wickets", "value", wickets)));
	}

	private int nextPredictionOver(String matchId, InningsState state) {
		int candidate = state.legalBalls() / 6 + 1;
		boolean started = Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS (SELECT 1 FROM balls
				               WHERE match_id = ? AND cycle = ? AND innings = ? AND over_number = ?)
				""", Boolean.class, matchId, state.cycle(), state.innings(), candidate));
		int nextOver = started ? candidate + 1 : candidate;
		return nextOver <= 20 ? nextOver : 0;
	}

	private long nextSeq(String matchId) {
		Long seq = jdbc.queryForObject(
				"SELECT COALESCE(MAX(seq), 0) + 1 FROM balls WHERE match_id = ?", Long.class, matchId);
		return seq == null ? 1 : seq;
	}

	private long nextCycleDeliveryIndex(String matchId, int cycle) {
		Long deliveries = jdbc.queryForObject(
				"SELECT COUNT(*) FROM balls WHERE match_id = ? AND cycle = ?", Long.class, matchId, cycle);
		return (deliveries == null ? 0 : deliveries) + 1;
	}

	private InningsState inningsState(String matchId, long latestSeq) {
		if (latestSeq == 0) {
			return new InningsState(0, 1, 0, 0, 0, BATTERS[0], BATTERS[1], 0);
		}

		Map<String, Object> latest = jdbc.queryForMap("""
				SELECT cycle, innings, next_striker, next_non_striker
				FROM balls WHERE match_id = ? ORDER BY seq DESC LIMIT 1
				""", matchId);
		int cycle = ((Number) latest.get("cycle")).intValue();
		int innings = ((Number) latest.get("innings")).intValue();
		String striker = (String) latest.get("next_striker");
		String nonStriker = (String) latest.get("next_non_striker");
		InningsTotals totals = totals(matchId, cycle, innings);
		long firstInningsRuns = innings == 2 ? totals(matchId, cycle, 1).runs() : 0;
		if (ScoringRules.inningsComplete(totals.legalBalls(), totals.wickets(), totals.runs(), innings, firstInningsRuns)) {
			if (innings == 1) {
				innings = 2;
				striker = BATTERS[0];
				nonStriker = BATTERS[1];
				totals = totals(matchId, cycle, innings);
				firstInningsRuns = totals(matchId, cycle, 1).runs();
			} else {
				cycle++;
				innings = 1;
				striker = BATTERS[0];
				nonStriker = BATTERS[1];
				totals = new InningsTotals(0, 0, 0);
				firstInningsRuns = 0;
			}
		}
		return new InningsState(cycle, innings, totals.legalBalls(), totals.wickets(), totals.runs(),
				striker, nonStriker, firstInningsRuns);
	}

	private InningsTotals totals(String matchId, int cycle, int innings) {
		return jdbc.queryForObject("""
				SELECT COALESCE(SUM(runs), 0) AS runs,
				       COALESCE(SUM(CASE WHEN wicket THEN 1 ELSE 0 END), 0) AS wickets,
				       COALESCE(SUM(CASE WHEN legal_delivery THEN 1 ELSE 0 END), 0) AS legal_balls
				FROM balls WHERE match_id = ? AND cycle = ? AND innings = ?
				""", (rs, rowNum) -> new InningsTotals(
				rs.getInt("legal_balls"), rs.getInt("wickets"), rs.getLong("runs")), matchId, cycle, innings);
	}

	private ScoringRules.Delivery plannedDelivery(long deliveryIndex) {
		int scenario = (int) (deliveryIndex % 19);
		if (scenario == 0) return new ScoringRules.Delivery(ScoringRules.ExtraType.WIDE, 0, 1, false);
		if (scenario == 1) return new ScoringRules.Delivery(ScoringRules.ExtraType.NO_BALL, 0, 1, false);
		if (scenario == 2) return new ScoringRules.Delivery(ScoringRules.ExtraType.BYE, 0, 1 + (int) (deliveryIndex % 3), false);
		boolean wicket = deliveryIndex % 31 == 7;
		int batterRuns = wicket ? 0 : BATTER_RUNS[(int) ((deliveryIndex * 7) % BATTER_RUNS.length)];
		return new ScoringRules.Delivery(ScoringRules.ExtraType.NONE, batterRuns, 0, wicket);
	}

	private String describe(ScoringRules.Delivery delivery) {
		if (delivery.wicket()) return "WICKET!";
		if (delivery.extraType() == ScoringRules.ExtraType.WIDE) return "Wide";
		if (delivery.extraType() == ScoringRules.ExtraType.NO_BALL) return "No-ball";
		if (delivery.extraType() == ScoringRules.ExtraType.BYE) return delivery.extras() + " bye" + (delivery.extras() == 1 ? "" : "s");
		return switch (delivery.batterRuns()) {
			case 0 -> "Dot ball";
			case 4 -> "FOUR!";
			case 6 -> "SIX!";
			default -> delivery.batterRuns() + " run" + (delivery.batterRuns() == 1 ? "" : "s");
		};
	}

	private double runRate(long runs, int legalBalls) {
		return legalBalls == 0 ? 0 : Math.round(runs * 600.0 / legalBalls) / 100.0;
	}

	private record InningsTotals(int legalBalls, int wickets, long runs) {}

	private record InningsState(
			int cycle, int innings, int legalBalls, int wickets, long runs,
			String striker, String nonStriker, long firstInningsRuns) {}
}
