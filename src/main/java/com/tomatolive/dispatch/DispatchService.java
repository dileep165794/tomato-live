package com.tomatolive.dispatch;

import com.tomatolive.auth.Role;
import com.tomatolive.auth.User;
import com.tomatolive.auth.UserRepository;
import com.tomatolive.common.AfterCommit;
import com.tomatolive.locations.RiderLocationStore;
import com.tomatolive.orders.Order;
import com.tomatolive.orders.OrderEvent;
import com.tomatolive.orders.OrderEventRepository;
import com.tomatolive.orders.OrderRepository;
import com.tomatolive.orders.OrderStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Service
public class DispatchService {
    static final double[] RADII_KM = {5, 10, 15};
    private static final int SEARCH_COUNT = 20;
    private static final int WIDE_SEARCH_COUNT = 1000;

    private final OrderRepository orders;
    private final OrderEventRepository events;
    private final DispatchOfferRepository offers;
    private final UserRepository users;
    private final RiderLocationStore locations;
    private final DispatchQueue queue;
    private final long offerTtlSeconds;
    private final BatchRule batchRule;
    private final Duration maxWait;

    public DispatchService(OrderRepository orders, OrderEventRepository events, DispatchOfferRepository offers,
                           UserRepository users, RiderLocationStore locations, DispatchQueue queue,
                           @Value("${app.dispatch.offer-ttl-seconds}") long offerTtlSeconds,
                           @Value("${app.dispatch.max-wait-minutes}") long maxWaitMinutes,
                           BatchRule batchRule) {
        this.orders = orders;
        this.events = events;
        this.offers = offers;
        this.users = users;
        this.locations = locations;
        this.queue = queue;
        this.offerTtlSeconds = offerTtlSeconds;
        this.batchRule = batchRule;
        this.maxWait = Duration.ofMinutes(maxWaitMinutes);
    }

    @Transactional
    public void dispatch(UUID orderId) {
        Order order = orders.lockById(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.READY || order.getRiderId() != null) {
            AfterCommit.run(() -> queue.done(orderId));
            return;
        }
        if (order.getReadyAt() != null && order.getReadyAt().isBefore(Instant.now().minus(maxWait))) {
            // Nobody took it for hours: stop searching so abandoned orders do not load the system forever.
            boolean logged = events.findFirstByOrderIdOrderByIdDesc(orderId)
                    .map(e -> e.getEventType().equals("DISPATCH_ABANDONED")).orElse(false);
            if (!logged) {
                events.save(new OrderEvent(orderId, "DISPATCH_ABANDONED", Map.of("max_wait_minutes", maxWait.toMinutes())));
            }
            AfterCommit.run(() -> queue.done(orderId));
            return;
        }
        if (offers.existsByOrderIdAndStatus(orderId, OfferStatus.PENDING)) {
            return; // one live offer per order; its acceptance or expiry drives the next step
        }
        // REJECTED means the rider was full or off-route at that moment, so they may be offered it again.
        Set<UUID> alreadyOffered = offers.findByOrderIdOrderByCreatedAt(orderId).stream()
                .filter(o -> o.getStatus() != OfferStatus.REJECTED)
                .map(DispatchOffer::getRiderId).collect(Collectors.toSet());

        // Only needed once there is a rider to choose, so an order with nobody nearby costs no extra Redis calls.
        Supplier<Double> surge = new Supplier<>() {
            private Double value;

            @Override
            public Double get() {
                if (value == null) {
                    value = SurgeCalculator.multiplier(
                            SurgeCalculator.ratio(queue.waitingCount(), locations.onlineCount()));
                }
                return value;
            }
        };

        for (double radius : RADII_KM) {
            List<String> found = locations.nearby(order.getPickupLat(), order.getPickupLng(), radius, SEARCH_COUNT);
            User rider = chooseRider(order, found, alreadyOffered, surge);
            if (rider == null && found.size() == SEARCH_COUNT) {
                // The 20 nearest are all busy or already tried; look further down the same radius.
                found = locations.nearby(order.getPickupLat(), order.getPickupLng(), radius, WIDE_SEARCH_COUNT);
                rider = chooseRider(order, found, alreadyOffered, surge);
            }
            if (rider != null) {
                DispatchOffer offer = offers.save(new DispatchOffer(orderId, rider.getId(), offerTtlSeconds));
                events.save(new OrderEvent(orderId, "OFFER_CREATED", Map.of(
                        "offer_id", offer.getId().toString(), "rider_id", rider.getId().toString(),
                        "radius_km", radius, "surge_multiplier", surge.get())));
                AfterCommit.run(() -> queue.resetAttempts(orderId));
                return;
            }
        }
        boolean alreadyLogged = events.findFirstByOrderIdOrderByIdDesc(orderId)
                .map(e -> e.getEventType().equals("NO_RIDER_AVAILABLE")).orElse(false);
        if (!alreadyLogged) {
            events.save(new OrderEvent(orderId, "NO_RIDER_AVAILABLE", Map.of("max_radius_km", RADII_KM[2])));
        }
        AfterCommit.run(() -> queue.retryLater(orderId));
    }

    private User chooseRider(Order order, List<String> nearestFirst, Set<UUID> excluded, Supplier<Double> surge) {
        List<UUID> ids = locations.onlineOnly(nearestFirst).stream()
                .map(UUID::fromString).filter(id -> !excluded.contains(id)).toList();
        if (ids.isEmpty()) {
            return null;
        }
        Map<UUID, User> byId = users.findAllById(new HashSet<>(ids)).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        List<User> riders = ids.stream().map(byId::get)
                .filter(u -> u != null && u.getRole() == Role.RIDER).toList();
        return RiderChoice.pick(riders, rider -> canTake(rider, order),
                rider -> rider.getActiveOrderCount() > 0, surge.get() > 1.0);
    }

    private boolean canTake(User rider, Order next) {
        return rider.getActiveOrderCount() < rider.getCapacity()
                && (rider.getActiveOrderCount() == 0 || orders.findActiveByRider(rider.getId()).stream()
                        .allMatch(current -> batchRule.sameRoute(current, next)));
    }

    /** The rider cannot take this offer, so move the order on now instead of waiting out the 30 seconds. */
    @Transactional
    public void release(UUID offerId) {
        DispatchOffer offer = offers.findById(offerId).orElse(null);
        if (offer == null) {
            return;
        }
        UUID orderId = offer.getOrderId();
        UUID riderId = offer.getRiderId();
        Order order = orders.lockById(orderId).orElse(null);
        boolean needsRider = order != null && order.getStatus() == OrderStatus.READY && order.getRiderId() == null;
        if (offers.reject(offerId) == 0) {
            return;
        }
        events.save(new OrderEvent(orderId, "OFFER_REJECTED",
                Map.of("offer_id", offerId.toString(), "rider_id", riderId.toString())));
        if (needsRider) {
            AfterCommit.run(() -> queue.enqueue(orderId));
        }
    }

    @Transactional
    public void expire(UUID offerId) {
        DispatchOffer offer = offers.findById(offerId).orElse(null);
        if (offer == null) {
            return;
        }
        UUID orderId = offer.getOrderId();
        UUID riderId = offer.getRiderId();
        Order order = orders.lockById(orderId).orElse(null);
        boolean needsRider = order != null && order.getStatus() == OrderStatus.READY && order.getRiderId() == null;
        if (offers.expire(offerId, Instant.now()) == 0) {
            return; // accepted or cancelled in the meantime
        }
        events.save(new OrderEvent(orderId, "OFFER_EXPIRED",
                Map.of("offer_id", offerId.toString(), "rider_id", riderId.toString())));
        if (needsRider) {
            AfterCommit.run(() -> queue.enqueue(orderId));
        }
    }
}
