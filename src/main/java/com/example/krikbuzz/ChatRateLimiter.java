package com.example.krikbuzz;

import java.util.List;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ChatRateLimiter {
	private static final long WINDOW_MILLIS = 10_000;
	private static final long MAX_MESSAGES = 5;
	private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT = new DefaultRedisScript<>("""
			local key = KEYS[1]
			local time = redis.call('TIME')
			local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
			local window = tonumber(ARGV[1])
			redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
			if redis.call('ZCARD', key) >= tonumber(ARGV[2]) then
				return 0
			end
			redis.call('ZADD', key, now, ARGV[3])
			redis.call('PEXPIRE', key, window)
			return 1
			""", Long.class);

	private final StringRedisTemplate redis;

	public ChatRateLimiter(StringRedisTemplate redis) {
		this.redis = redis;
	}

	public void checkAndRecord(long userId) {
		Long allowed = redis.execute(RATE_LIMIT_SCRIPT, List.of("chat:rate:" + userId),
				Long.toString(WINDOW_MILLIS), Long.toString(MAX_MESSAGES), UUID.randomUUID().toString());
		if (allowed == null) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Chat rate limit is unavailable");
		}
		if (allowed == 0) {
			throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Chat is limited to five messages per ten seconds");
		}
	}
}
