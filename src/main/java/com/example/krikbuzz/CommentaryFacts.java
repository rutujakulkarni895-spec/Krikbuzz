package com.example.krikbuzz;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public record CommentaryFacts(int over, int ball, String description, int runs, boolean wicket) {
	public String hash() {
		try {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			try (DataOutputStream data = new DataOutputStream(bytes)) {
				data.writeInt(over);
				data.writeInt(ball);
				byte[] descriptionBytes = description.getBytes(StandardCharsets.UTF_8);
				data.writeInt(descriptionBytes.length);
				data.write(descriptionBytes);
				data.writeInt(runs);
				data.writeBoolean(wicket);
			}
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
		} catch (IOException | NoSuchAlgorithmException exception) {
			throw new IllegalStateException("Could not hash ball facts", exception);
		}
	}

	public LlmClient.CommentaryInput toLlmInput() {
		return new LlmClient.CommentaryInput(hash(), over, ball, description, runs, wicket);
	}

	public String template() {
		if (wicket) return "A wicket falls.";
		if (runs >= 6) return "The ball is struck for six.";
		if (runs >= 4) return "The ball reaches the boundary.";
		if (runs == 0) return "A dot ball.";
		return "The batters run between the wickets.";
	}
}
