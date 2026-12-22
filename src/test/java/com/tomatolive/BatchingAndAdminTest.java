package com.tomatolive;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BatchingAndAdminTest extends ApiHarness {
    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    private String readyOrderTo(Actors a, double dropLat, double dropLng) {
        Response r = send("POST", "/api/orders", a.customer().token(), Map.of("restaurant_id", a.restaurant().id(),
                "total", 250.00, "dropoff_lat", dropLat, "dropoff_lng", dropLng),
                Map.of("Idempotency-Key", UUID.randomUUID().toString()));
        check(r, 201);
        String orderId = r.body().path("id").asText();
        check(pay(orderId, "evt_" + UUID.randomUUID()), 200);
        check(status(orderId, a.restaurant(), "ACCEPTED"), 200);
        check(status(orderId, a.restaurant(), "READY"), 200);
        return orderId;
    }

    private List<String> awaitOffers(Actor rider, int count) {
        return await(() -> {
            var found = offers(rider).body().path("offers");
            return found.size() == count ? found.findValuesAsText("offer_id") : null;
        }, 15);
    }

    @Test
    void secondOrderOnAnotherRouteIsRefusedAndReleased() {
        Area area = Area.random();
        Actors a = actors(area, 1, 2);
        Actor rider = a.riders().get(0);
        readyOrderTo(a, area.lat() + 0.01, area.lng());
        readyOrderTo(a, area.lat() - 0.10, area.lng());
        List<String> ids = awaitOffers(rider, 2);

        check(accept(rider, ids.get(0)), 200);
        Response second = accept(rider, ids.get(1));
        check(second, 409);
        assertEquals("BATCH_NOT_COMPATIBLE", second.errorCode());
        awaitOffers(rider, 0);
    }

    @Test
    void orderRefusedByAFullRiderMovesOnWithoutWaitingForTheTimeout() {
        Area area = Area.random();
        Actors a = actors(area, 1, 1);
        Actor full = a.riders().get(0);
        readyOrder(a);
        readyOrder(a);
        List<String> ids = awaitOffers(full, 2);
        Actor spare = actors(area, 1, 1).riders().get(0);

        check(accept(full, ids.get(0)), 200);
        check(accept(full, ids.get(1)), 409);
        awaitOffers(spare, 1); // within 15s, well inside the 30s offer lifetime
    }

    @Test
    void adminTokenNeedsTheSecretAndCanReadAnyOrder() {
        check(send("POST", "/api/auth/admin-token", null, null, Map.of()), 401);
        check(send("POST", "/api/auth/admin-token", null, null, Map.of("X-Admin-Secret", "wrong")), 401);
        Response token = send("POST", "/api/auth/admin-token", null, null,
                Map.of("X-Admin-Secret", "test-admin-secret-123456"));
        check(token, 200);

        String orderId = newOrder(actors(Area.random(), 0, 2));
        check(get("/api/orders/" + orderId, token.body().path("token").asText()), 200);
    }

    @Test
    void demoLoginWorksOnlyWithTheRightPassword() {
        check(post("/api/auth/login", null, Map.of("username", "demo-customer", "password", "wrong")), 401);
        Response ok = post("/api/auth/login", null,
                Map.of("username", "demo-customer", "password", "test-demo-password"));
        check(ok, 200);
        assertEquals("CUSTOMER", ok.body().path("role").asText());
    }

    @Test
    void sameIdempotencyKeyForTwoCustomersGivesTwoOrders() {
        Actors a = actors(Area.random(), 0, 2);
        Actors b = actors(Area.random(), 0, 2);
        String key = "shared-key-" + UUID.randomUUID();
        Response first = send("POST", "/api/orders", a.customer().token(),
                Map.of("restaurant_id", a.restaurant().id(), "total", 10), Map.of("Idempotency-Key", key));
        Response other = send("POST", "/api/orders", b.customer().token(),
                Map.of("restaurant_id", b.restaurant().id(), "total", 10), Map.of("Idempotency-Key", key));
        Response again = send("POST", "/api/orders", a.customer().token(),
                Map.of("restaurant_id", a.restaurant().id(), "total", 10), Map.of("Idempotency-Key", key));
        check(first, 201);
        check(other, 201);
        check(again, 200);
        assertEquals(first.body().path("id").asText(), again.body().path("id").asText());
        assertEquals(false, first.body().path("id").asText().equals(other.body().path("id").asText()));
    }

    @Test
    void malformedOrderBodiesAreClientErrorsNotCrashes() {
        Actors a = actors(Area.random(), 0, 2);
        Map<String, String> key = Map.of("Idempotency-Key", UUID.randomUUID().toString());
        String nullItem = "{\"restaurant_id\":\"" + a.restaurant().id() + "\",\"items\":[null]}";
        check(send("POST", "/api/orders", a.customer().token(), nullItem, key), 400);
        String halfPoint = "{\"restaurant_id\":\"" + a.restaurant().id() + "\",\"total\":5,\"pickup_lat\":10}";
        check(send("POST", "/api/orders", a.customer().token(), halfPoint,
                Map.of("Idempotency-Key", UUID.randomUUID().toString())), 400);
        Response missing = send("POST", "/api/orders", a.customer().token(), "{}",
                Map.of("Idempotency-Key", UUID.randomUUID().toString()));
        check(missing, 400);
        assertEquals(true, missing.body().path("error").path("details").has("restaurant_id"));
    }

    @Test
    void anOrderNobodyTakesForHoursIsAbandonedNotRetriedForever() {
        Area area = Area.random();
        Actors a = actors(area, 0, 2);
        String orderId = readyOrder(a);
        jdbc.update("UPDATE orders SET ready_at = now() - interval '3 hours' WHERE id = ?::uuid", orderId);
        await(() -> jdbc.queryForObject("SELECT count(*) FROM order_events WHERE order_id = ?::uuid "
                + "AND event_type = 'DISPATCH_ABANDONED'", Integer.class, orderId) > 0 ? Boolean.TRUE : null, 30);
    }

    @Test
    void testActorsCanBePlacedNextToThePolesAndTheDateLine() {
        for (int i = 0; i < 30; i++) {
            check(post("/api/eval/actors", null, Map.of("riders", 5, "restaurants", 1, "customers", 1,
                    "near", Map.of("lat", 85.0, "lng", 179.99), "rider_capacity", 2)), 200);
            check(post("/api/eval/actors", null, Map.of("riders", 5, "restaurants", 1, "customers", 1,
                    "near", Map.of("lat", -84.9, "lng", -179.99), "rider_capacity", 2)), 200);
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    com.tomatolive.dispatch.DispatchQueue queue;
    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.data.redis.core.StringRedisTemplate redis;

    @Test
    void onlyRecentlyWaitingOrdersCountAsDemand() {
        long before = queue.waitingCount();
        String old = UUID.randomUUID().toString();
        String fresh = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        redis.opsForZSet().add("dispatch:waiting-by-time", old, now - 3_600_000); // an hour ago
        redis.opsForZSet().add("dispatch:waiting-by-time", fresh, now);
        try {
            assertEquals(before + 1, queue.waitingCount());
        } finally {
            redis.opsForZSet().remove("dispatch:waiting-by-time", old, fresh);
        }
    }

    @Test
    void supportAnswerSaysWhyItIsNotFromTheModel() {
        Actors a = actors(Area.random(), 0, 2);
        String orderId = newOrder(a);
        Response r = post("/api/support/ask", a.customer().token(),
                Map.of("order_id", orderId, "question", "where is my order?"));
        check(r, 200);
        assertEquals("deterministic", r.body().path("source").asText());
        assertEquals("not_configured", r.body().path("fallback_reason").asText());
        assertEquals("PLACED", r.body().path("status").asText());
    }
}
