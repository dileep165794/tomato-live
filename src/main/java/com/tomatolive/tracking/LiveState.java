package com.tomatolive.tracking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.RedisKeys;
import com.tomatolive.orders.Order;
import com.tomatolive.orders.OrderStatus;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Redis view of an active order: rider position, the fields needed for ETA, and event publishing. */
@Component
public class LiveState {
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public LiveState(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    public record Position(double lat, double lng, long updatedAt) {}

    public record Snapshot(Long etaSeconds, Position riderLocation) {}

    public Position riderPosition(UUID riderId) {
        List<Object> v = redis.opsForHash().multiGet(RedisKeys.riderPos(riderId), List.of("lat", "lng", "updated_at"));
        if (v.get(0) == null || v.get(1) == null || v.get(2) == null) {
            return null;
        }
        return new Position(Double.parseDouble(v.get(0).toString()), Double.parseDouble(v.get(1).toString()),
                Long.parseLong(v.get(2).toString()));
    }

    public Snapshot snapshot(Order order) {
        // A finished order must not keep exposing where the rider is.
        Position p = order.getRiderId() == null || order.getStatus().isTerminal()
                ? null : riderPosition(order.getRiderId());
        Long eta = EtaCalculator.etaSeconds(order.getStatus(), p == null ? null : p.lat(), p == null ? null : p.lng(),
                order.getPickupLat(), order.getPickupLng(), order.getDropoffLat(), order.getDropoffLng());
        return new Snapshot(eta, p);
    }

    public void saveMeta(Order order) {
        String key = RedisKeys.orderMeta(order.getId());
        redis.opsForHash().putAll(key, Map.of(
                "status", order.getStatus().name(),
                "plat", String.valueOf(order.getPickupLat()), "plng", String.valueOf(order.getPickupLng()),
                "dlat", String.valueOf(order.getDropoffLat()), "dlng", String.valueOf(order.getDropoffLng())));
        redis.expire(key, Duration.ofHours(24));
    }

    public void linkRider(UUID riderId, UUID orderId) {
        redis.opsForSet().add(RedisKeys.riderOrders(riderId), orderId.toString());
    }

    public void unlinkRider(UUID riderId, UUID orderId) {
        redis.opsForSet().remove(RedisKeys.riderOrders(riderId), orderId.toString());
    }

    public void publish(String type, Order order) {
        Snapshot s = snapshot(order);
        publish(order.getId(), event(type, order.getId(), order.getStatus(), order.getRiderId(), s));
    }

    public Map<String, Object> event(String type, UUID orderId, OrderStatus status, UUID riderId, Snapshot s) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        event.put("order_id", orderId);
        event.put("status", status);
        event.put("rider_id", riderId);
        event.put("rider_location", s.riderLocation() == null ? null : Map.of(
                "lat", s.riderLocation().lat(), "lng", s.riderLocation().lng(),
                "updated_at", s.riderLocation().updatedAt()));
        event.put("eta_seconds", s.etaSeconds());
        event.put("timestamp", Instant.now().toString());
        return event;
    }

    public String json(Map<String, Object> event) {
        try {
            return mapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise tracking event", e);
        }
    }

    private void publish(UUID orderId, Map<String, Object> event) {
        redis.convertAndSend(RedisKeys.track(orderId), json(event));
    }

    /** Called on each GPS ping: Redis reads and publishes only, never the database. */
    public void broadcastLocation(UUID riderId, Position position) {
        Set<String> orderIds = redis.opsForSet().members(RedisKeys.riderOrders(riderId));
        if (orderIds == null) {
            return;
        }
        for (String id : orderIds) {
            UUID orderId = UUID.fromString(id);
            Map<Object, Object> meta = redis.opsForHash().entries(RedisKeys.orderMeta(orderId));
            if (meta.isEmpty()) {
                continue;
            }
            OrderStatus status = OrderStatus.valueOf(meta.get("status").toString());
            if (status.isTerminal()) {
                continue;
            }
            Long eta = EtaCalculator.etaSeconds(status, position.lat(), position.lng(),
                    number(meta, "plat"), number(meta, "plng"), number(meta, "dlat"), number(meta, "dlng"));
            publish(orderId, event("LOCATION_UPDATE", orderId, status, riderId, new Snapshot(eta, position)));
        }
    }

    private static double number(Map<Object, Object> meta, String field) {
        return Double.parseDouble(meta.get(field).toString());
    }
}
