package com.tomatolive.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.RedisScript;

@Configuration
public class RedisScripts {
    @Bean
    RedisScript<Long> evictOfflineScript() {
        return RedisScript.of(new ClassPathResource("lua/evict_offline.lua"), Long.class);
    }

    @Bean
    RedisScript<Long> promoteRetriesScript() {
        return RedisScript.of(new ClassPathResource("lua/promote_retries.lua"), Long.class);
    }

    @Bean
    RedisScript<Long> rateLimitScript() {
        return RedisScript.of(new ClassPathResource("lua/rate_limit.lua"), Long.class);
    }
}
