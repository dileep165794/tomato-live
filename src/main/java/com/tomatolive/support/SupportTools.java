package com.tomatolive.support;

import com.tomatolive.dispatch.DispatchOfferRepository;
import com.tomatolive.locations.RiderLocationStore;
import com.tomatolive.orders.Order;
import com.tomatolive.orders.OrderEventRepository;
import com.tomatolive.orders.OrderRepository;
import com.tomatolive.tracking.LiveState;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The only data the assistant can see. All four are read-only. */
@Component
public class SupportTools {
    public static final List<String> NAMES = List.of(
            "get_order_details", "get_order_timeline", "get_rider_live_location", "get_dispatch_attempts");

    private final OrderRepository orders;
    private final OrderEventRepository events;
    private final DispatchOfferRepository offers;
    private final LiveState live;

    public SupportTools(OrderRepository orders, OrderEventRepository events, DispatchOfferRepository offers,
                        LiveState live) {
        this.orders = orders;
        this.events = events;
        this.offers = offers;
        this.live = live;
    }

    public Map<String, Object> getOrderDetails(UUID orderId) {
        Order o = orders.findById(orderId).orElseThrow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order_id", o.getId());
        out.put("status", o.getStatus().name());
        out.put("payment_status", o.getPaymentStatus().name());
        out.put("total", o.getTotal());
        out.put("rider_assigned", o.getRiderId() != null);
        out.put("placed_at", text(o.getPlacedAt()));
        out.put("accepted_at", text(o.getAcceptedAt()));
        out.put("ready_at", text(o.getReadyAt()));
        out.put("picked_up_at", text(o.getPickedUpAt()));
        out.put("delivered_at", text(o.getDeliveredAt()));
        out.put("cancelled_at", text(o.getCancelledAt()));
        out.put("eta_seconds", live.snapshot(o).etaSeconds());
        return out;
    }

    public List<Map<String, Object>> getOrderTimeline(UUID orderId) {
        return events.findByOrderIdOrderById(orderId).stream().map(e -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("event", e.getEventType());
            out.put("at", text(e.getCreatedAt()));
            return out;
        }).toList();
    }

    public Map<String, Object> getRiderLiveLocation(UUID riderId) {
        LiveState.Position p = riderId == null ? null : live.riderPosition(riderId);
        if (p == null) {
            return Map.of("available", false);
        }
        long age = Instant.now().getEpochSecond() - p.updatedAt();
        return Map.of("available", true, "lat", p.lat(), "lng", p.lng(), "seconds_since_update", age,
                "online", age <= RiderLocationStore.OFFLINE_AFTER_SECONDS);
    }

    public List<Map<String, Object>> getDispatchAttempts(UUID orderId) {
        return offers.findByOrderIdOrderByCreatedAt(orderId).stream().map(o -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", o.getStatus().name());
            out.put("offered_at", text(o.getCreatedAt()));
            out.put("expires_at", text(o.getExpiresAt()));
            return out;
        }).toList();
    }

    private static String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
