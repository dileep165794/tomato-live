package com.tomatolive.tracking;

import com.tomatolive.common.RedisKeys;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration
public class TrackingRedisConfig {
    @Bean
    RedisMessageListenerContainer trackingListenerContainer(RedisConnectionFactory factory, TrackingGateway gateway) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        container.addMessageListener(gateway, new PatternTopic(RedisKeys.TRACK_PREFIX + "*"));
        return container;
    }
}
