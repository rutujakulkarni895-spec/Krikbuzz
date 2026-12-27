package com.example.krikbuzz;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class BallWebSocketHandler extends TextWebSocketHandler {
	private static final Logger logger = LoggerFactory.getLogger(BallWebSocketHandler.class);

	private final BallService ballService;
	private final WebSocketHub webSocketHub;

	public BallWebSocketHandler(BallService ballService, WebSocketHub webSocketHub) {
		this.ballService = ballService;
		this.webSocketHub = webSocketHub;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) throws Exception {
		try {
			Map<String, String> query = parseQuery(session.getUri());
			String matchId = query.get("matchId");
			long since = Long.parseLong(query.getOrDefault("since", "0"));
			if (matchId == null || matchId.isBlank() || since < 0 || !ballService.matchExists(matchId)) {
				session.close(CloseStatus.BAD_DATA);
				return;
			}
			webSocketHub.subscribe(session, matchId, since, ballService);
		} catch (IllegalArgumentException exception) {
			session.close(CloseStatus.BAD_DATA);
		}
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
		session.close(CloseStatus.NOT_ACCEPTABLE.withReason("This WebSocket only streams ball events"));
	}

	@Override
	public void handleTransportError(WebSocketSession session, Throwable exception) {
		logger.debug("WebSocket transport error for {}", session.getId(), exception);
		webSocketHub.unsubscribe(session.getId());
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		webSocketHub.unsubscribe(session.getId());
	}

	private Map<String, String> parseQuery(URI uri) {
		Map<String, String> values = new HashMap<>();
		if (uri == null || uri.getRawQuery() == null) return values;
		for (String pair : uri.getRawQuery().split("&")) {
			int separator = pair.indexOf('=');
			String key = separator < 0 ? pair : pair.substring(0, separator);
			String value = separator < 0 ? "" : pair.substring(separator + 1);
			values.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
		}
		return values;
	}
}
