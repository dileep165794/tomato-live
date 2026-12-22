package com.tomatolive;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DispatchConcurrencyTest extends ApiHarness {
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void fiftyConcurrentAcceptsForOneOrderProduceExactlyOneWinner() throws Exception {
        Area area = Area.random();
        Actors shop = actors(area, 0, 2);
        // Riders ~100 km away: the dispatcher ignores them, so the test controls every offer.
        Actors riders = actors(new Area(area.lat() + 0.9, area.lng()), 50, 2);
        String orderId = readyOrder(shop);

        List<Callable<Response>> calls = new ArrayList<>();
        for (Actor rider : riders.riders()) {
            UUID offerId = UUID.randomUUID();
            jdbc.update("INSERT INTO dispatch_offers (id, order_id, rider_id, status, expires_at) "
                            + "VALUES (?, ?::uuid, ?::uuid, 'PENDING', now() + interval '30 seconds')",
                    offerId, orderId, rider.id());
            calls.add(() -> accept(rider, offerId.toString()));
        }
        List<Response> results = concurrently(calls);

        assertEquals(1, results.stream().filter(r -> r.status() == 200).count());
        assertEquals(49, results.stream().filter(r -> r.status() == 409).count());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch_offers WHERE order_id = ?::uuid "
                + "AND status = 'ACCEPTED'", Integer.class, orderId));
        assertEquals(1, jdbc.queryForObject("SELECT COALESCE(sum(active_order_count), 0) FROM users "
                + "WHERE id IN (SELECT rider_id FROM dispatch_offers WHERE order_id = ?::uuid)", Integer.class, orderId));
    }

    @Test
    void twentyConcurrentAcceptsNeverExceedRiderCapacity() throws Exception {
        Actors a = actors(Area.random(), 1, 2);
        Actor rider = a.riders().get(0);
        for (int i = 0; i < 20; i++) {
            readyOrder(a);
        }
        Response all = await(() -> {
            Response r = offers(rider);
            return r.body().path("offers").size() == 20 ? r : null;
        }, 25);

        List<Callable<Response>> calls = new ArrayList<>();
        all.body().path("offers").forEach(o -> calls.add(() -> accept(rider, o.path("offer_id").asText())));
        List<Response> results = concurrently(calls);

        assertEquals(2, results.stream().filter(r -> r.status() == 200).count());
        assertTrue(results.stream().filter(r -> r.status() != 200)
                .allMatch(r -> r.status() == 409 && r.errorCode().equals("RIDER_CAPACITY_EXCEEDED")));
        assertEquals(2, jdbc.queryForObject("SELECT active_order_count FROM users WHERE id = ?::uuid",
                Integer.class, rider.id()));
    }

    @Test
    void acceptingAfterTheThirtySecondTimeoutIsRejected() throws Exception {
        Actors a = actors(Area.random(), 1, 2);
        Actor rider = a.riders().get(0);
        readyOrder(a);
        String offerId = await(() -> {
            Response r = offers(rider);
            return r.body().path("offers").isEmpty() ? null : r.body().path("offers").get(0).path("offer_id").asText();
        }, 10);
        Thread.sleep(31_000);

        Response late = accept(rider, offerId);
        check(late, 409);
        assertEquals("OFFER_EXPIRED_OR_INVALID", late.errorCode());
    }

    @Test
    void forgedStaleAndReplayedWebhooksAreRejected() {
        Actors a = actors(Area.random(), 0, 2);
        String orderId = newOrder(a);
        String body = paymentBody(orderId, "evt_" + UUID.randomUUID());
        long now = Instant.now().getEpochSecond();

        check(webhook(body, sign(body, now, "wrong-secret")), 401);
        check(webhook(body, sign(body, now - 301, SECRET)), 401);
        check(webhook(body, "garbage"), 401);
        check(webhook(body, sign(body, now, SECRET)), 200);
        Response replay = webhook(body, sign(body, now, SECRET));
        check(replay, 409);
        assertEquals("WEBHOOK_REPLAYED", replay.errorCode());
    }

    @Test
    void illegalTransitionsAreConflicts() {
        Actors a = actors(Area.random(), 0, 2);
        String orderId = newOrder(a);

        Response unpaid = status(orderId, a.restaurant(), "ACCEPTED");
        check(unpaid, 409);
        assertEquals("PAYMENT_REQUIRED", unpaid.errorCode());
        check(status(orderId, a.restaurant(), "READY"), 409);
        check(status(orderId, a.restaurant(), "DELIVERED"), 409);
        check(status(orderId, a.customer(), "CANCELLED"), 200);
        check(status(orderId, a.restaurant(), "ACCEPTED"), 409);
    }

    @Test
    void duplicateIdempotencyKeysReturnTheSameOrder() throws Exception {
        Actors a = actors(Area.random(), 0, 2);
        String key = UUID.randomUUID().toString();
        List<Callable<Response>> calls = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            calls.add(() -> createOrder(a, key));
        }
        List<Response> results = concurrently(calls);

        assertEquals(1, results.stream().filter(r -> r.status() == 201).count());
        assertEquals(19, results.stream().filter(r -> r.status() == 200).count());
        assertEquals(1, results.stream().map(r -> r.body().path("id").asText()).distinct().count());
        check(send("POST", "/api/orders", a.customer().token(),
                Map.of("restaurant_id", a.restaurant().id(), "total", 1), Map.of()), 400);
    }

    @Test
    void fullDeliveryFreesCapacity() {
        Actors a = actors(Area.random(), 1, 2);
        Actor rider = a.riders().get(0);
        String orderId = readyOrder(a);
        String offerId = await(() -> {
            Response r = offers(rider);
            return r.body().path("offers").isEmpty() ? null : r.body().path("offers").get(0).path("offer_id").asText();
        }, 10);
        check(accept(rider, offerId), 200);
        check(status(orderId, rider, "PICKED_UP"), 200);
        check(status(orderId, a.customer(), "CANCELLED"), 409);
        check(status(orderId, rider, "DELIVERED"), 200);

        assertEquals(0, jdbc.queryForObject("SELECT active_order_count FROM users WHERE id = ?::uuid",
                Integer.class, rider.id()));
        Response view = get("/api/orders/" + orderId, a.customer().token());
        check(view, 200);
        assertEquals("DELIVERED", view.body().path("status").asText());
        assertTrue(view.body().path("rider_location").isNull());
    }

    @Test
    void trackingStreamStartsWithSnapshot() throws Exception {
        Actors a = actors(Area.random(), 0, 2);
        String orderId = newOrder(a);
        HttpResponse<InputStream> response = http.send(HttpRequest.newBuilder(URI.create(
                        "http://localhost:" + port + "/api/orders/" + orderId + "/track?token=" + a.customer().token()))
                .build(), HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("event:snapshot", reader.readLine());
            assertTrue(reader.readLine().contains("\"status\":\"PLACED\""));
        }
    }

    @Test
    void supportExplainsAnUnpaidOrderAndEnforcesOwnership() {
        Actors a = actors(Area.random(), 0, 2);
        Actors stranger = actors(Area.random(), 0, 2);
        String orderId = newOrder(a);
        Map<String, String> body = Map.of("order_id", orderId, "question", "Where is my order?");

        Response r = post("/api/support/ask", a.customer().token(), body);
        check(r, 200);
        assertEquals("PAYMENT_PENDING", r.body().path("classification").asText());
        check(post("/api/support/ask", stranger.customer().token(), body), 403);
        check(get("/api/orders/" + orderId, null), 401);
    }

    @Test
    void rateLimiterAnswers429() {
        Actors a = actors(Area.random(), 0, 2);
        String orderId = newOrder(a);
        Response last = null;
        for (int i = 0; i < 320; i++) {
            last = get("/api/orders/" + orderId, a.customer().token());
            if (last.status() == 429) {
                break;
            }
        }
        check(last, 429);
        assertEquals("300", last.headers().firstValue("X-RateLimit-Limit").orElse(""));
        assertEquals("0", last.headers().firstValue("X-RateLimit-Remaining").orElse(""));
    }
}
