package com.tomatolive.locations;

import com.tomatolive.common.RedisKeys;
import com.tomatolive.tracking.LiveState;
import org.springframework.dao.DataAccessException;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class RiderLocationStore {
    public static final long OFFLINE_AFTER_SECONDS = 60;

    private final StringRedisTemplate redis;
    private final RedisScript<Long> evictOfflineScript;

    public RiderLocationStore(StringRedisTemplate redis, RedisScript<Long> evictOfflineScript) {
        this.redis = redis;
        this.evictOfflineScript = evictOfflineScript;
    }

    /** One pipelined round trip, no database access. */
    public LiveState.Position record(UUID riderId, double lat, double lng) {
        long now = Instant.now().getEpochSecond();
        String id = riderId.toString();
        redis.executePipelined(new SessionCallback<Object>() {
            @Override
            @SuppressWarnings("unchecked")
            public <K, V> Object execute(RedisOperations<K, V> operations) throws DataAccessException {
                RedisOperations<String, String> ops = (RedisOperations<String, String>) operations;
                ops.opsForGeo().add(RedisKeys.RIDERS_GEO, new Point(lng, lat), id);
                ops.opsForZSet().add(RedisKeys.RIDERS_HEARTBEAT, id, now);
                ops.opsForHash().putAll(RedisKeys.riderPos(id), Map.of(
                        "lat", String.valueOf(lat), "lng", String.valueOf(lng), "updated_at", String.valueOf(now)));
                ops.expire(RedisKeys.riderPos(id), Duration.ofHours(1));
                return null;
            }
        });
        return new LiveState.Position(lat, lng, now);
    }

    /** Rider ids within the radius, nearest first. */
    public List<String> nearby(double lat, double lng, double radiusKm, int count) {
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().search(
                RedisKeys.RIDERS_GEO,
                GeoReference.fromCoordinate(lng, lat),
                new Distance(radiusKm, RedisGeoCommands.DistanceUnit.KILOMETERS),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().sortAscending().limit(count));
        if (results == null) {
            return List.of();
        }
        return results.getContent().stream().map(r -> r.getContent().getName()).toList();
    }

    /** Keeps only riders whose heartbeat is younger than 60 seconds, preserving order. */
    public List<String> onlineOnly(List<String> riderIds) {
        if (riderIds.isEmpty()) {
            return List.of();
        }
        List<Double> scores = redis.opsForZSet().score(RedisKeys.RIDERS_HEARTBEAT, riderIds.toArray());
        long cutoff = Instant.now().getEpochSecond() - OFFLINE_AFTER_SECONDS;
        List<String> online = new ArrayList<>();
        for (int i = 0; scores != null && i < riderIds.size(); i++) {
            Double score = scores.get(i);
            if (score != null && score >= cutoff) {
                online.add(riderIds.get(i));
            }
        }
        return online;
    }

    public long onlineCount() {
        long cutoff = Instant.now().getEpochSecond() - OFFLINE_AFTER_SECONDS;
        Long count = redis.opsForZSet().count(RedisKeys.RIDERS_HEARTBEAT, cutoff, Double.POSITIVE_INFINITY);
        return count == null ? 0 : count;
    }

    public void evictOffline() {
        long cutoff = Instant.now().getEpochSecond() - OFFLINE_AFTER_SECONDS;
        redis.execute(evictOfflineScript, List.of(RedisKeys.RIDERS_HEARTBEAT, RedisKeys.RIDERS_GEO),
                String.valueOf(cutoff));
    }
}
