package com.example.krikbuzz;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface CommentaryCache {
	Map<String, String> findAll(Collection<String> factHashes);

	void insertMissing(Map<String, String> commentary);

	String getOrInsertTemplate(CommentaryFacts facts);

	List<Map<String, Object>> findSince(String matchId, long since);
}
