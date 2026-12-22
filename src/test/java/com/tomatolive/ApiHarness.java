package com.tomatolive;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Runs against real PostgreSQL and Redis: docker compose up -d postgres redis, then mvn test.
 * Uses Redis database 1 so a running app (database 0) does not consume the tests' dispatch queue.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.redis.database=1",
        "app.eval.enabled=true",
        "app.llm.api-key=",
        "app.admin.secret=test-admin-secret-123456",
        "app.demo.password=test-demo-password",
        "app.rate-limit.default-per-minute=300"
})
abstract class ApiHarness {
    static final String SECRET = "whsec_aiopen_r2_test";
    static final ObjectMapper MAPPER = new ObjectMapper();
    final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    record Response(int status, JsonNode body, java.net.http.HttpHeaders headers) {
        String errorCode() { return body.path("error").path("code").asText(); }
    }

    record Actor(String id, String token) {}

    record Area(double lat, double lng) {
        static Area random() {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            return new Area(r.nextDouble(-60, 60), r.nextDouble(-170, 170));
        }
    }

    record Actors(List<Actor> riders, Actor restaurant, Actor customer) {}

    Response send(String method, String path, String token, Object body, Map<String, String> headers) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
            if (token != null) {
                request.header("Authorization", "Bearer " + token);
            }
            headers.forEach(request::header);
            if (body == null) {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                String json = body instanceof String s ? s : MAPPER.writeValueAsString(body);
                request.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(json));
            }
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode parsed = response.body().isBlank() ? MAPPER.createObjectNode() : MAPPER.readTree(response.body());
            return new Response(response.statusCode(), parsed, response.headers());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Response post(String path, String token, Object body) { return send("POST", path, token, body, Map.of()); }

    Response get(String path, String token) { return send("GET", path, token, null, Map.of()); }

    Actors actors(Area area, int riders, int capacity) {
        Response r = post("/api/eval/actors", null, Map.of("riders", riders, "restaurants", 1, "customers", 1,
                "near", Map.of("lat", area.lat(), "lng", area.lng()), "rider_capacity", capacity));
        check(r, 200);
        List<Actor> list = new ArrayList<>();
        r.body().path("riders").forEach(n -> list.add(actor(n)));
        return new Actors(list, actor(r.body().path("restaurants").get(0)), actor(r.body().path("customers").get(0)));
    }

    private static Actor actor(JsonNode n) {
        return new Actor(n.path("id").asText(), n.path("token").asText());
    }

    Response createOrder(Actors a, String key) {
        return send("POST", "/api/orders", a.customer().token(),
                Map.of("restaurant_id", a.restaurant().id(), "total", 250.00), Map.of("Idempotency-Key", key));
    }

    String newOrder(Actors a) {
        Response r = createOrder(a, UUID.randomUUID().toString());
        check(r, 201);
        return r.body().path("id").asText();
    }

    Response status(String orderId, Actor actor, String status) {
        return post("/api/orders/" + orderId + "/status", actor.token(), Map.of("status", status));
    }

    String readyOrder(Actors a) {
        String orderId = newOrder(a);
        check(pay(orderId, "evt_" + UUID.randomUUID()), 200);
        check(status(orderId, a.restaurant(), "ACCEPTED"), 200);
        check(status(orderId, a.restaurant(), "READY"), 200);
        return orderId;
    }

    static String sign(String body, long t, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "t=" + t + ",v1=" + HexFormat.of().formatHex(
                    mac.doFinal((t + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String paymentBody(String orderId, String eventId) {
        return "{\"id\":\"" + eventId + "\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\",\"amount\":250.00}}";
    }

    Response webhook(String body, String signature) {
        return send("POST", "/api/payments/webhook", null, body, Map.of("X-Signature", signature));
    }

    Response pay(String orderId, String eventId) {
        String body = paymentBody(orderId, eventId);
        return webhook(body, sign(body, Instant.now().getEpochSecond(), SECRET));
    }

    Response offers(Actor rider) {
        return get("/api/riders/" + rider.id() + "/offers", rider.token());
    }

    Response accept(Actor rider, String offerId) {
        return post("/api/riders/" + rider.id() + "/offers/" + offerId + "/accept", rider.token(), null);
    }

    static <T> T await(Supplier<T> probe, int seconds) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            T value = probe.get();
            if (value != null) {
                return value;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Timed out after " + seconds + "s");
    }

    static <T> List<T> concurrently(List<Callable<T>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(calls.size())) {
            List<Future<T>> futures = calls.stream().map(c -> pool.submit(() -> {
                start.await();
                return c.call();
            })).toList();
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get(60, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    static void check(Response response, int expected) {
        if (response.status() != expected) {
            throw new AssertionError("Expected " + expected + " but got " + response.status() + ": " + response.body());
        }
    }
}
