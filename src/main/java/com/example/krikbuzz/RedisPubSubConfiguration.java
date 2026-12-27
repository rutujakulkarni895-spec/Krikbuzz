package com.example.krikbuzz;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class RedisPubSubConfiguration {
	public static final String EVENTS_CHANNEL = "krikbuzz:events";

	@Bean
	ChannelTopic krikbuzzEventsTopic() {
		return new ChannelTopic(EVENTS_CHANNEL);
	}

	@Bean
	ThreadPoolTaskExecutor redisEventExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(1);
		executor.setMaxPoolSize(1);
		executor.setThreadNamePrefix("redis-events-");
		return executor;
	}

	@Bean
	RedisMessageListenerContainer redisMessageListenerContainer(
			RedisConnectionFactory connectionFactory,
			WebSocketHub webSocketHub,
			ChannelTopic krikbuzzEventsTopic,
			ThreadPoolTaskExecutor redisEventExecutor) {
		RedisMessageListenerContainer container = new RedisMessageListenerContainer();
		container.setConnectionFactory(connectionFactory);
		container.setTaskExecutor(redisEventExecutor);
		container.addMessageListener(webSocketHub, krikbuzzEventsTopic);
		return container;
	}
}
