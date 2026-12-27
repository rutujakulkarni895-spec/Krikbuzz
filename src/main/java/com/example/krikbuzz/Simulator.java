package com.example.krikbuzz;

import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class Simulator {
	private static final String LEADER_KEY = "krikbuzz:simulator:leader";
	private static final DefaultRedisScript<Long> ACQUIRE_OR_RENEW = new DefaultRedisScript<>("""
			if redis.call('GET', KEYS[1]) == ARGV[1] then
				redis.call('PEXPIRE', KEYS[1], ARGV[2])
				return 1
			end
			if redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2], 'NX') then
				return 1
			end
			return 0
			""", Long.class);

	private final BallService ballService;
	private final StringRedisTemplate redis;
	private final String instanceId = UUID.randomUUID().toString();

	public Simulator(BallService ballService, StringRedisTemplate redis) {
		this.ballService = ballService;
		this.redis = redis;
	}

	@Scheduled(fixedRate = 2500, initialDelay = 1000)
	public void bowlDemoBall() {
		Long leader = redis.execute(
				ACQUIRE_OR_RENEW, java.util.List.of(LEADER_KEY), instanceId, "10000");
		if (leader == null) {
			throw new IllegalStateException("Redis did not return simulator leadership status");
		}
		if (leader == 1) ballService.bowl("demo");
	}
}
