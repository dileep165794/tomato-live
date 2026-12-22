package com.tomatolive.dispatch;

import com.tomatolive.auth.UserRepository;
import com.tomatolive.common.AfterCommit;
import com.tomatolive.common.ApiException;
import com.tomatolive.orders.Order;
import com.tomatolive.orders.OrderEvent;
import com.tomatolive.orders.OrderEventRepository;
import com.tomatolive.orders.OrderRepository;
import com.tomatolive.tracking.LiveState;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OfferService {
    private final DispatchOfferRepository offers;
    private final OrderRepository orders;
    private final OrderEventRepository events;
    private final UserRepository users;
    private final DispatchQueue queue;
    private final LiveState live;
    private final BatchRule batchRule;

    public OfferService(DispatchOfferRepository offers, OrderRepository orders, OrderEventRepository events,
                        UserRepository users, DispatchQueue queue, LiveState live,
                        BatchRule batchRule) {
        this.offers = offers;
        this.orders = orders;
        this.events = events;
        this.users = users;
        this.queue = queue;
        this.live = live;
        this.batchRule = batchRule;
    }

    public record OfferRef(UUID offerId, UUID orderId) {}

    public record Accepted(UUID offerId, UUID orderId, String status, Long etaSeconds) {}

    public List<OfferRef> activeOffers(UUID riderId) {
        return offers.findByRiderIdAndStatusAndExpiresAtAfterOrderByCreatedAt(riderId, OfferStatus.PENDING, Instant.now())
                .stream().map(o -> new OfferRef(o.getId(), o.getOrderId())).toList();
    }

    /** Any thrown ApiException rolls back every step. */
    @Transactional
    public Accepted accept(UUID riderId, UUID offerId) {
        UUID orderId = offers.findById(offerId)
                .filter(o -> o.getRiderId().equals(riderId))
                .map(DispatchOffer::getOrderId)
                .orElseThrow(OfferService::unavailable);

        // Serialise all accepts for one order. Without this, two riders each lock their own offer row
        // and then deadlock while cancelling each other's.
        orders.lockById(orderId).orElseThrow(OfferService::unavailable);

        if (offers.accept(offerId, riderId, Instant.now()) == 0) {
            throw unavailable();
        }
        if (orders.assignRider(orderId, riderId) == 0) {
            throw ApiException.conflict("ORDER_ALREADY_ASSIGNED", "Order is already assigned or no longer ready");
        }
        if (users.incrementActiveOrders(riderId) == 0) {
            throw ApiException.conflict("RIDER_CAPACITY_EXCEEDED", "Rider is already at capacity");
        }
        // The increment above locked the rider row, so concurrent accepts by this rider are seen here.
        Order accepted = orders.findById(orderId).orElseThrow(OfferService::unavailable);
        boolean offRoute = orders.findActiveByRider(riderId).stream()
                .anyMatch(other -> !other.getId().equals(orderId) && !batchRule.sameRoute(other, accepted));
        if (offRoute) {
            throw ApiException.conflict("BATCH_NOT_COMPATIBLE", "This order is not on the rider's current route");
        }
        offers.cancelOthers(orderId, offerId);
        events.save(new OrderEvent(orderId, "RIDER_ASSIGNED",
                Map.of("offer_id", offerId.toString(), "rider_id", riderId.toString())));

        Order order = orders.findById(orderId).orElseThrow(OfferService::unavailable);
        AfterCommit.run(() -> {
            live.saveMeta(order);
            live.linkRider(riderId, orderId);
            queue.done(orderId);
            live.publish("RIDER_ASSIGNED", order);
        });
        return new Accepted(offerId, orderId, OfferStatus.ACCEPTED.name(), live.snapshot(order).etaSeconds());
    }

    private static ApiException unavailable() {
        return ApiException.conflict("OFFER_EXPIRED_OR_INVALID", "Offer has expired or is no longer available");
    }
}
