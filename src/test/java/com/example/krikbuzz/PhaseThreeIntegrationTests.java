package com.example.krikbuzz;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "app.ask.daily-limit=20")
@AutoConfigureMockMvc
@Transactional
@Import(PhaseThreeIntegrationTests.FakeLlmConfiguration.class)
class PhaseThreeIntegrationTests {
	private static final String PASSWORD = "phase-three-password-123";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private BallService ballService;

	@Autowired
	private CommentaryService commentaryService;

	@Autowired
	private FakeLlmClient fakeLlmClient;

	@Autowired
	private ObjectMapper objectMapper;

	private String email;
	private String matchId;
	private String token;

	@BeforeEach
	void createFanAndMatch() throws Exception {
		fakeLlmClient.chatAllowed = true;
		fakeLlmClient.commentaryText = "A delivery is played.";
		String suffix = UUID.randomUUID().toString();
		email = "phase-three-" + suffix + "@example.test";
		matchId = "t-" + suffix;
		jdbc.update("INSERT INTO matches (id, home_team, away_team) VALUES (?, 'Test Home', 'Test Away')", matchId);

		MvcResult signup = mockMvc.perform(post("/api/auth/signup")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(
								new AuthController.SignupRequest(email, PASSWORD, "Phase Three Fan"))))
				.andExpect(status().isOk())
				.andReturn();
		token = objectMapper.readTree(signup.getResponse().getContentAsString()).get("token").asString();
	}

	@Test
	void signupTokenCanLogInAgain() throws Exception {
		mockMvc.perform(post("/api/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new AuthController.LoginRequest(email, PASSWORD))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.user.role").value("FAN"))
				.andExpect(jsonPath("$.token").isNotEmpty());
	}

	@Test
	void predictionRejectsDuplicateForOneUserAndOver() throws Exception {
		String prediction = predictionBody(1, 1, "6-10");
		mockMvc.perform(post("/api/matches/{matchId}/predictions", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(prediction))
				.andExpect(status().isOk());

		mockMvc.perform(post("/api/matches/{matchId}/predictions", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(prediction))
				.andExpect(status().isConflict());
	}

	@Test
	void predictionIsRejectedAfterTheOverHasStarted() throws Exception {
		ballService.bowl(matchId);

		mockMvc.perform(post("/api/matches/{matchId}/predictions", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(predictionBody(1, 1, "0-5")))
				.andExpect(status().isConflict());
	}

	@Test
	void sixthChatMessageWithinTenSecondsIsRateLimited() throws Exception {
		for (int message = 0; message < 5; message++) {
			mockMvc.perform(post("/api/matches/{matchId}/chat", matchId)
							.header("Authorization", "Bearer " + token)
							.contentType(MediaType.APPLICATION_JSON)
							.content(objectMapper.writeValueAsString(new ChatController.ChatRequest("Good over " + message))))
					.andExpect(status().isOk());
		}

		mockMvc.perform(post("/api/matches/{matchId}/chat", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new ChatController.ChatRequest("One more message"))))
				.andExpect(status().isTooManyRequests());
	}

	@Test
	void blocklistedChatMessageIsRejected() throws Exception {
		mockMvc.perform(post("/api/matches/{matchId}/chat", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new ChatController.ChatRequest("This is a scam"))))
				.andExpect(status().isUnprocessableEntity());
	}

	@Test
	void askUsesOnlySupportedQuestionsAndJavaComputedScore() throws Exception {
		mockMvc.perform(post("/api/matches/{matchId}/ask", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new AskController.AskRequest("What is the score?"))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.answer").value("Innings 1: 0/0 in 0.0 overs (run rate 0.0)."));

		mockMvc.perform(post("/api/matches/{matchId}/ask", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new AskController.AskRequest("Who will win?"))))
				.andExpect(status().isUnprocessableEntity());
	}

	@Test
	void inningsSummaryReturnsThreeHighlightsFromSavedBalls() throws Exception {
		ballService.bowl(matchId);

		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
						.get("/api/matches/{matchId}/innings-summary", matchId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.innings").value(1))
						.andExpect(jsonPath("$.overs").value("0.0"))
				.andExpect(jsonPath("$.highlights.length()").value(3))
				.andExpect(jsonPath("$.highlights[0].label").value("Top-scoring delivery"));
	}

	@Test
	void askIsLimitedPerUserByTheDailyRedisCounter() throws Exception {
		for (int request = 0; request < 20; request++) {
			mockMvc.perform(post("/api/matches/{matchId}/ask", matchId)
							.header("Authorization", "Bearer " + token)
							.contentType(MediaType.APPLICATION_JSON)
							.content(objectMapper.writeValueAsString(new AskController.AskRequest("What is the score?"))))
					.andExpect(status().isOk());
		}

		mockMvc.perform(post("/api/matches/{matchId}/ask", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new AskController.AskRequest("What is the score?"))))
				.andExpect(status().isTooManyRequests());
	}

	@Test
	void commentaryIsGeneratedAsynchronouslyAndCachedOncePerBall() throws Exception {
		ballService.bowl(matchId);
		int previousCallCount = fakeLlmClient.commentaryCalls.get();

		commentaryService.generateNextBatch(matchId);
		commentaryService.generateNextBatch(matchId);

		org.junit.jupiter.api.Assertions.assertTrue(fakeLlmClient.commentaryCalls.get() > previousCallCount);
		org.junit.jupiter.api.Assertions.assertTrue(jdbc.queryForObject(
				"SELECT COUNT(*) FROM commentary_cache", Long.class) > 0);
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
						.get("/api/matches/{matchId}/commentary", matchId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.commentary[0].text").isNotEmpty());
	}

	@Test
	void llmModerationRejectsChatAfterBlocklistPasses() throws Exception {
		fakeLlmClient.chatAllowed = false;

		mockMvc.perform(post("/api/matches/{matchId}/chat", matchId)
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new ChatController.ChatRequest("A normal message"))))
				.andExpect(status().isUnprocessableEntity());
	}

	private String predictionBody(int innings, int over, String bucket) throws Exception {
		return objectMapper.writeValueAsString(new PredictionController.PredictionRequest(innings, over, bucket));
	}

	@TestConfiguration
	static class FakeLlmConfiguration {
		@Bean
		@Primary
		FakeLlmClient fakeLlmClient() {
			return new FakeLlmClient();
		}
	}
}
