package com.example.krikbuzz;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class RedisDailyCounter {
	private static final DefaultRedisScript<Long> INCREMENT_IF_UNDER_LIMIT = new DefaultRedisScript<>("""
			local current = tonumber(redis.call('GET', KEYS[1]) or '0')
			local limit = tonumber(ARGV[1])
			if current >= limit then return 0 end
			local count = redis.call('INCR', KEYS[1])
			if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[2]) end
			return 1
			""", Long.class);

	private final StringRedisTemplate redis;

	public RedisDailyCounter(StringRedisTemplate redis) {
		this.redis = redis;
	}

	public boolean tryAcquire(String key, int dailyLimit) {
		if (dailyLimit < 1) throw new IllegalArgumentException("Daily limit must be greater than zero");
		Instant nextUtcDay = LocalDate.now(ZoneOffset.UTC).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
		long ttlSeconds = Math.max(1, Duration.between(Instant.now(), nextUtcDay).toSeconds());
		Long accepted = redis.execute(INCREMENT_IF_UNDER_LIMIT, List.of(key),
				Integer.toString(dailyLimit), Long.toString(ttlSeconds));
		if (accepted == null) throw new IllegalStateException("Redis daily counter did not return a result");
		return accepted == 1;
	}
}
