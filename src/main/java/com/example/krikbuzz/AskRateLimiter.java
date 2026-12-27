package com.example.krikbuzz;

import java.time.LocalDate;
import java.time.ZoneOffset;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AskRateLimiter {
	private final RedisDailyCounter counters;
	private final int dailyLimit;

	public AskRateLimiter(
			RedisDailyCounter counters,
			@Value("${app.ask.daily-limit:20}") int dailyLimit) {
		if (dailyLimit < 1) throw new IllegalArgumentException("ASK_DAILY_LIMIT must be greater than zero");
		this.counters = counters;
		this.dailyLimit = dailyLimit;
	}

	public void checkAndRecord(long userId) {
		try {
			String key = "ask:daily:" + userId + ":" + LocalDate.now(ZoneOffset.UTC);
			if (!counters.tryAcquire(key, dailyLimit)) {
				throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Ask is limited to %d questions per day"
						.formatted(dailyLimit));
			}
		} catch (ResponseStatusException exception) {
			throw exception;
		} catch (RuntimeException exception) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Ask rate limit is unavailable", exception);
		}
	}
}
