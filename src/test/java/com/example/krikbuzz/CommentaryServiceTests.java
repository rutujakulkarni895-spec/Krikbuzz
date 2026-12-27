package com.example.krikbuzz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class CommentaryServiceTests {
	@Test
	void secondCycleReusesFactCacheWithoutCallingLlmAgain() {
		List<CommentaryFacts> cycleFacts = java.util.stream.IntStream.range(0, 20)
				.mapToObj(index -> new CommentaryFacts(
						index / 6 + 1, index % 6 + 1, index % 2 == 0 ? "Dot ball" : "1 run",
						index % 2, false))
				.toList();
		BallService ballService = mock(BallService.class);
		when(ballService.previewNextCommentaryFacts("demo", 20)).thenReturn(cycleFacts);

		FakeLlmClient fake = new FakeLlmClient();
		InMemoryCommentaryCache cache = new InMemoryCommentaryCache();
		CommentaryService service = new CommentaryService(
				mock(JdbcTemplate.class), ballService, new LlmService(fake), cache);

		service.generateNextBatch("demo");
		assertEquals(1, fake.commentaryCalls.get());

		service.generateNextBatch("demo");
		assertEquals(1, fake.commentaryCalls.get());
		assertEquals(20, cache.entries.size());
	}

	private static final class InMemoryCommentaryCache implements CommentaryCache {
		private final Map<String, String> entries = new ConcurrentHashMap<>();

		@Override
		public Map<String, String> findAll(Collection<String> factHashes) {
			Map<String, String> found = new HashMap<>();
			for (String hash : factHashes) {
				if (entries.containsKey(hash)) found.put(hash, entries.get(hash));
			}
			return found;
		}

		@Override
		public void insertMissing(Map<String, String> commentary) {
			commentary.forEach(entries::putIfAbsent);
		}

		@Override
		public String getOrInsertTemplate(CommentaryFacts facts) {
			return entries.computeIfAbsent(facts.hash(), ignored -> facts.template());
		}

		@Override
		public List<Map<String, Object>> findSince(String matchId, long since) {
			return List.of();
		}
	}
}
