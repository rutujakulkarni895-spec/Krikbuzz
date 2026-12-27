package com.example.krikbuzz;

import java.util.Comparator;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

@Component
public class WebSocketHub implements MessageListener {
	private static final Logger logger = LoggerFactory.getLogger(WebSocketHub.class);
	private static final int CLIENT_QUEUE_CAPACITY = 4096;
	private static final int PENDING_REPLAY_CAPACITY = 8192;
	private static final int REPLAY_PAGE_SIZE = 256;

	private final ConcurrentHashMap<String, Client> clients = new ConcurrentHashMap<>();
	private final ObjectMapper objectMapper;
	private final StringRedisTemplate redis;
	private final ObjectProvider<BallService> ballServiceProvider;

	public WebSocketHub(
			ObjectMapper objectMapper,
			StringRedisTemplate redis,
			ObjectProvider<BallService> ballServiceProvider) {
		this.objectMapper = objectMapper;
		this.redis = redis;
		this.ballServiceProvider = ballServiceProvider;
	}

	public void subscribe(WebSocketSession session, String matchId, long since, BallService ballService) {
		Client client = new Client(session, matchId, since);
		clients.put(session.getId(), client);
		client.writer = Thread.ofVirtual().name("ws-writer-" + session.getId()).start(() -> writeToClient(client));
		client.replayer = Thread.ofVirtual().name("ws-replay-" + session.getId()).start(() -> replay(client, ballService));
	}

	public void publish(String matchId, Map<String, Object> ball) {
		publishJson(matchId, ball);
	}

	public void publishEvent(String matchId, Map<String, Object> event) {
		publishJson(matchId, event);
	}

	private void publishJson(String matchId, Map<String, Object> event) {
		String json;
		try {
			Map<String, Object> envelope = new java.util.LinkedHashMap<>(event);
			envelope.put("matchId", matchId);
			json = objectMapper.writeValueAsString(envelope);
		} catch (Exception exception) {
			logger.error("Could not encode WebSocket event {} for broadcast", event.get("type"), exception);
			return;
		}
		redis.convertAndSend(RedisPubSubConfiguration.EVENTS_CHANNEL, json);
	}

	@Override
	public void onMessage(Message message, byte[] pattern) {
		try {
			String json = new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8);
			Map<String, Object> event = objectMapper.readValue(
					json, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
			String matchId = (String) event.get("matchId");
			if (matchId == null) {
				logger.warn("Ignoring Redis event without a match id");
				return;
			}
			event.remove("matchId");
			String clientJson = serialize(event);
			if (clientJson != null) dispatch(matchId, event, clientJson);
		} catch (Exception exception) {
			logger.error("Could not decode Redis WebSocket event", exception);
		}
	}

	private void dispatch(String matchId, Map<String, Object> event, String json) {
		boolean sequenceBall = "ball".equals(event.get("type"));
		for (Client client : clients.values()) {
			if (!client.matchId.equals(matchId) || client.closed) continue;
			boolean accepted;
			synchronized (client) {
				if (client.replaying) {
					if (client.pendingLive.size() + client.pendingEvents.size() >= PENDING_REPLAY_CAPACITY) {
						accepted = false;
					} else {
						if (sequenceBall) {
							client.pendingLive.add(event);
						} else {
							client.pendingEvents.add(json);
						}
						accepted = true;
					}
				} else if (sequenceBall) {
					accepted = enqueueWithBackfill(client, event, json);
				} else {
					accepted = client.outbound.offer(json);
				}
			}
			if (!accepted) disconnect(client);
		}
	}

	private boolean enqueueWithBackfill(Client client, Map<String, Object> ball, String json) {
		long seq = ((Number) ball.get("seq")).longValue();
		if (seq <= client.lastQueuedSeq) return true;
		BallService ballService = ballServiceProvider.getObject();
		while (seq > client.lastQueuedSeq + 1) {
			var missing = ballService.findSince(client.matchId, client.lastQueuedSeq, REPLAY_PAGE_SIZE);
			if (missing.isEmpty()) return false;
			long previousSeq = client.lastQueuedSeq;
			for (Map<String, Object> replayed : missing) {
				long replayedSeq = ((Number) replayed.get("seq")).longValue();
				if (replayedSeq >= seq) break;
				if (!enqueue(client, serialize(replayed), replayedSeq)) return false;
			}
			if (client.lastQueuedSeq == previousSeq) return false;
		}
		return enqueue(client, json, seq);
	}

	private String serialize(Map<String, Object> event) {
		try {
			return objectMapper.writeValueAsString(event);
		} catch (Exception exception) {
			logger.error("Could not encode a backfilled WebSocket event", exception);
			return null;
		}
	}

	public void unsubscribe(String sessionId) {
		Client client = clients.remove(sessionId);
		if (client != null) disconnect(client);
	}

	private void replay(Client client, BallService ballService) {
		try {
			long replayedThrough = client.since;
			while (true) {
				var storedBalls = ballService.findSince(client.matchId, replayedThrough, REPLAY_PAGE_SIZE);
				if (storedBalls.isEmpty()) break;
				for (Map<String, Object> ball : storedBalls) {
					if (!enqueueReplay(client, ball)) return;
					replayedThrough = ((Number) ball.get("seq")).longValue();
				}
			}
			while (true) {
				Map<String, Object> pending;
				String pendingEvent;
				synchronized (client) {
					if (client.closed) return;
					pending = client.pendingLive.poll();
					pendingEvent = pending == null ? client.pendingEvents.poll() : null;
					if (pending == null && pendingEvent == null) {
						client.replaying = false;
						return;
					}
				}
				if (pending != null) {
					String json = serialize(pending);
					if (json == null) {
						disconnect(client);
						return;
					}
					synchronized (client) {
						if (!enqueueWithBackfill(client, pending, json)) {
							disconnect(client);
							return;
						}
					}
				} else {
					client.outbound.put(pendingEvent);
				}
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			disconnect(client);
		} catch (RuntimeException exception) {
			logger.error("Could not replay balls to WebSocket client {}", client.session.getId(), exception);
			disconnect(client);
		}
	}

	private boolean enqueueReplay(Client client, Map<String, Object> ball) throws InterruptedException {
		long seq = ((Number) ball.get("seq")).longValue();
		synchronized (client) {
			if (client.closed) return false;
			if (seq <= client.lastQueuedSeq) return true;
		}
		String json;
		try {
			json = objectMapper.writeValueAsString(ball);
		} catch (Exception exception) {
			logger.error("Could not encode ball {} for WebSocket client {}", seq, client.session.getId(), exception);
			disconnect(client);
			return false;
		}
		client.outbound.put(json);
		synchronized (client) {
			if (client.closed) return false;
			if (seq > client.lastQueuedSeq) client.lastQueuedSeq = seq;
		}
		return true;
	}

	private boolean enqueue(Client client, String json, long seq) {
		if (seq <= client.lastQueuedSeq) return true;
		if (json == null || !client.outbound.offer(json)) return false;
		client.lastQueuedSeq = seq;
		return true;
	}

	private void writeToClient(Client client) {
		try {
			while (!client.closed && client.session.isOpen()) {
				String json = client.outbound.poll(1, TimeUnit.SECONDS);
				if (json != null) client.session.sendMessage(new TextMessage(json));
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		} catch (Exception exception) {
			logger.debug("WebSocket client {} disconnected while sending", client.session.getId(), exception);
		} finally {
			client.closed = true;
			clients.remove(client.session.getId(), client);
			Thread replayer = client.replayer;
			if (replayer != null) replayer.interrupt();
			try {
				if (client.session.isOpen()) client.session.close(CloseStatus.NORMAL);
			} catch (Exception exception) {
				logger.debug("Could not close WebSocket client {}", client.session.getId(), exception);
			}
		}
	}

	private void disconnect(Client client) {
		client.closed = true;
		clients.remove(client.session.getId(), client);
		Thread writer = client.writer;
		if (writer != null) writer.interrupt();
		Thread replayer = client.replayer;
		if (replayer != null) replayer.interrupt();
	}

	private static final class Client {
		private final WebSocketSession session;
		private final String matchId;
		private final long since;
		private final ArrayBlockingQueue<String> outbound = new ArrayBlockingQueue<>(CLIENT_QUEUE_CAPACITY);
		private final PriorityBlockingQueue<Map<String, Object>> pendingLive =
				new PriorityBlockingQueue<>(16, Comparator.comparingLong(ball -> ((Number) ball.get("seq")).longValue()));
		private final ArrayDeque<String> pendingEvents = new ArrayDeque<>();
		private long lastQueuedSeq;
		private boolean replaying = true;
		private volatile boolean closed;
		private Thread writer;
		private Thread replayer;

		private Client(WebSocketSession session, String matchId, long since) {
			this.session = session;
			this.matchId = matchId;
			this.since = since;
			this.lastQueuedSeq = since;
		}
	}
}
