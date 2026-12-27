package com.example.krikbuzz;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
	private static final Logger logger = LoggerFactory.getLogger(JwtService.class);
	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

	private final ObjectMapper objectMapper;
	private final byte[] secret;
	private final long expirationHours;

	public JwtService(
			ObjectMapper objectMapper,
			@Value("${app.jwt.secret:}") String configuredSecret,
			@Value("${app.jwt.expiration-hours:24}") long expirationHours) {
		this.objectMapper = objectMapper;
		if (configuredSecret == null || configuredSecret.isBlank()) {
			logger.warn("JWT_SECRET is unset; using a temporary signing key that will invalidate tokens on restart");
			this.secret = java.util.UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
		} else {
			if (configuredSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
				throw new IllegalArgumentException("JWT_SECRET must be at least 32 bytes");
			}
			this.secret = configuredSecret.getBytes(StandardCharsets.UTF_8);
		}
		this.expirationHours = expirationHours;
	}

	public String create(long userId, String email, String role) {
		try {
			String header = ENCODER.encodeToString(objectMapper.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
			String payload = ENCODER.encodeToString(objectMapper.writeValueAsBytes(Map.of(
					"sub", userId, "email", email, "role", role, "exp", Instant.now().plusSeconds(expirationHours * 3600).getEpochSecond())));
			String content = header + "." + payload;
			return content + "." + ENCODER.encodeToString(sign(content));
		} catch (Exception exception) {
			throw new IllegalStateException("Could not create authentication token", exception);
		}
	}

	public Claims verify(String token) {
		try {
			String[] parts = token.split("\\.", -1);
			if (parts.length != 3 || !MessageDigest.isEqual(sign(parts[0] + "." + parts[1]), DECODER.decode(parts[2]))) {
				throw new IllegalArgumentException("Invalid token");
			}
			Map<String, Object> payload = objectMapper.readValue(DECODER.decode(parts[1]), new TypeReference<>() {});
			if (((Number) payload.get("exp")).longValue() <= Instant.now().getEpochSecond()) {
				throw new IllegalArgumentException("Expired token");
			}
			String role = (String) payload.get("role");
			if (!"FAN".equals(role) && !"ADMIN".equals(role)) {
				throw new IllegalArgumentException("Invalid token role");
			}
			return new Claims(((Number) payload.get("sub")).longValue(), (String) payload.get("email"), role);
		} catch (Exception exception) {
			throw new IllegalArgumentException("Invalid or expired token", exception);
		}
	}

	private byte[] sign(String content) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(secret, "HmacSHA256"));
		return mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
	}

	public record Claims(long userId, String email, String role) {}
}
