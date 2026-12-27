package com.example.krikbuzz;

import java.util.List;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ChatModeration {
	private final List<Pattern> blockedWords;

	public ChatModeration(@Value("${app.chat.blocklist:spam,scam}") String configuredBlocklist) {
		this.blockedWords = java.util.Arrays.stream(configuredBlocklist.split(","))
				.map(String::trim)
				.filter(word -> !word.isEmpty())
				.map(word -> Pattern.compile("(?iu)(?<![\\p{L}\\p{N}_])" + Pattern.quote(word) + "(?![\\p{L}\\p{N}_])"))
				.toList();
	}

	public boolean isBlocked(String text) {
		return blockedWords.stream().anyMatch(pattern -> pattern.matcher(text).find());
	}
}
