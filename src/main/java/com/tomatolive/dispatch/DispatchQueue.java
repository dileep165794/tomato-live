package com.tomatolive.dispatch;

import com.tomatolive.common.RedisKeys;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Component
public class DispatchQueue {
    private static final long RETRY_DELAY_MILLIS = 2000;

    private final StringRedisTemplate redis;
    private final RedisScript<Long> promoteRetriesScript;

    public DispatchQueue(StringRedisTemplate redis, RedisScript<Long> promoteRetriesScript) {
        this.redis = redis;
        this.promoteRetriesScript = promoteRetriesScript;
    }

    public void enqueue(UUID orderId) {
        redis.opsForSet().add(RedisKeys.DISPATCH_WAITING, orderId.toString());
        redis.opsForList().leftPush(RedisKeys.DISPATCH_QUEUE, orderId.toString());
    }

    /** Blocks for up to the timeout; returns null when nothing arrived. */
    public UUID take(Duration timeout) {
        String id = redis.opsForList().rightPop(RedisKeys.DISPATCH_QUEUE, timeout);
        return id == null ? null : UUID.fromString(id);
    }

    public void retryLater(UUID orderId) {
        redis.opsForZSet().add(RedisKeys.DISPATCH_RETRY, orderId.toString(),
                System.currentTimeMillis() + RETRY_DELAY_MILLIS);
    }

    public boolean awaitingRetry(UUID orderId) {
        return redis.opsForZSet().score(RedisKeys.DISPATCH_RETRY, orderId.toString()) != null;
    }

    public void promoteDueRetries() {
        redis.execute(promoteRetriesScript, List.of(RedisKeys.DISPATCH_RETRY, RedisKeys.DISPATCH_QUEUE),
                String.valueOf(System.currentTimeMillis()));
    }

    /** The order no longer needs a rider. */
    public void done(UUID orderId) {
        redis.opsForSet().remove(RedisKeys.DISPATCH_WAITING, orderId.toString());
        redis.opsForZSet().remove(RedisKeys.DISPATCH_RETRY, orderId.toString());
    }

    public long waitingCount() { return orZero(redis.opsForSet().size(RedisKeys.DISPATCH_WAITING)); }
    public long queueDepth() { return orZero(redis.opsForList().size(RedisKeys.DISPATCH_QUEUE)); }
    public long retryDepth() { return orZero(redis.opsForZSet().zCard(RedisKeys.DISPATCH_RETRY)); }

    private static long orZero(Long value) { return value == null ? 0 : value; }
}
