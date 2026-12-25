package com.example.krikbuzz;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class Simulator {
	private final BallService ballService;

	public Simulator(BallService ballService) {
		this.ballService = ballService;
	}

	@Scheduled(fixedRate = 2500, initialDelay = 1000)
	public void bowlDemoBall() {
		ballService.bowl("demo");
	}
}
