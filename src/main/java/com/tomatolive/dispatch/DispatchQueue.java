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
    /** Waits between dispatch attempts for an order nobody can take: quick at first, then slow. */
    private static final long[] RETRY_DELAYS_MILLIS = {2000, 2000, 4000, 4000, 8000, 8000, 15000, 15000, 30000};

    private final StringRedisTemplate redis;
    private final RedisScript<Long> promoteRetriesScript;

    public DispatchQueue(StringRedisTemplate redis, RedisScript<Long> promoteRetriesScript) {
        this.redis = redis;
        this.promoteRetriesScript = promoteRetriesScript;
    }

    /** Only orders that started waiting recently count as demand; older ones are stuck, not surging. */
    static final java.time.Duration DEMAND_WINDOW = java.time.Duration.ofMinutes(10);

    public void enqueue(UUID orderId) {
        // Keeps the first time the order started waiting, even if it is queued again after an expired offer.
        redis.opsForZSet().addIfAbsent(RedisKeys.DISPATCH_WAITING, orderId.toString(), System.currentTimeMillis());
        redis.opsForList().leftPush(RedisKeys.DISPATCH_QUEUE, orderId.toString());
    }

    /** Blocks for up to the timeout; returns null when nothing arrived. */
    public UUID take(Duration timeout) {
        String id = redis.opsForList().rightPop(RedisKeys.DISPATCH_QUEUE, timeout);
        return id == null ? null : UUID.fromString(id);
    }

    static long retryDelayMillis(long attempt) {
        return RETRY_DELAYS_MILLIS[(int) Math.min(Math.max(attempt, 1) - 1, RETRY_DELAYS_MILLIS.length - 1)];
    }

    public void retryLater(UUID orderId) {
        Long attempt = redis.opsForHash().increment(RedisKeys.DISPATCH_ATTEMPTS, orderId.toString(), 1);
        redis.opsForZSet().add(RedisKeys.DISPATCH_RETRY, orderId.toString(),
                System.currentTimeMillis() + retryDelayMillis(attempt == null ? 1 : attempt));
    }

    /** A rider was found, so the next time the order needs one the retries start fast again. */
    public void resetAttempts(UUID orderId) {
        redis.opsForHash().delete(RedisKeys.DISPATCH_ATTEMPTS, orderId.toString());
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
        redis.opsForZSet().remove(RedisKeys.DISPATCH_WAITING, orderId.toString());
        redis.opsForZSet().remove(RedisKeys.DISPATCH_RETRY, orderId.toString());
        resetAttempts(orderId);
    }

    public long waitingCount() {
        double since = System.currentTimeMillis() - DEMAND_WINDOW.toMillis();
        return orZero(redis.opsForZSet().count(RedisKeys.DISPATCH_WAITING, since, Double.POSITIVE_INFINITY));
    }

    /** Forgets orders that have waited longer than the give-up time, so the set cannot grow forever. */
    public void trimWaiting(java.time.Duration olderThan) {
        redis.opsForZSet().removeRangeByScore(RedisKeys.DISPATCH_WAITING, Double.NEGATIVE_INFINITY,
                System.currentTimeMillis() - olderThan.toMillis());
    }
    public long queueDepth() { return orZero(redis.opsForList().size(RedisKeys.DISPATCH_QUEUE)); }
    public long retryDepth() { return orZero(redis.opsForZSet().zCard(RedisKeys.DISPATCH_RETRY)); }

    private static long orZero(Long value) { return value == null ? 0 : value; }
}
