package com.example.krikbuzz;

import java.time.LocalDate;
import java.time.ZoneOffset;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LlmDailyQuota {
	private final RedisDailyCounter counters;
	private final int dailyLimit;

	public LlmDailyQuota(
			RedisDailyCounter counters,
			@Value("${app.gemini.daily-call-limit:100}") int dailyLimit) {
		if (dailyLimit < 1) throw new IllegalArgumentException("GEMINI_DAILY_CALL_LIMIT must be greater than zero");
		this.counters = counters;
		this.dailyLimit = dailyLimit;
	}

	public boolean tryAcquire() {
		String key = "llm:gemini:calls:" + LocalDate.now(ZoneOffset.UTC);
		return counters.tryAcquire(key, dailyLimit);
	}
}
