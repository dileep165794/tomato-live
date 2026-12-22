package com.tomatolive;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BatchingAndAdminTest extends ApiHarness {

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
}
