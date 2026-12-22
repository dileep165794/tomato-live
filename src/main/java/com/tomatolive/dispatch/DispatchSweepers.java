package com.tomatolive.dispatch;

import com.tomatolive.orders.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
public class DispatchSweepers {
    private static final Logger log = LoggerFactory.getLogger(DispatchSweepers.class);

    private final DispatchOfferRepository offers;
    private final OrderRepository orders;
    private final DispatchService service;
    private final DispatchQueue queue;
    private final int maxWaitMinutes;

    public DispatchSweepers(DispatchOfferRepository offers, OrderRepository orders,
                            DispatchService service, DispatchQueue queue,
                            @Value("${app.dispatch.max-wait-minutes}") int maxWaitMinutes) {
        this.offers = offers;
        this.orders = orders;
        this.service = service;
        this.queue = queue;
        this.maxWaitMinutes = maxWaitMinutes;
    }

    @Scheduled(fixedDelay = 1000)
    void expireOffers() {
        for (UUID offerId : offers.findExpiredPendingIds(Instant.now())) {
            try {
                service.expire(offerId);
            } catch (RuntimeException e) {
                log.warn("Could not expire offer {}, will retry: {}", offerId, e.getMessage());
            }
        }
    }

    @Scheduled(fixedDelay = 500)
    void promoteRetries() {
        queue.promoteDueRetries();
    }

    /** Repairs entries lost to a crash or Redis restart. Duplicates are harmless because dispatch is idempotent. */
    @Scheduled(fixedDelay = 15000, initialDelay = 5000)
    void reconcile() {
        queue.trimWaiting(java.time.Duration.ofMinutes(maxWaitMinutes));
        for (UUID orderId : orders.findUnofferedReadyOrders(maxWaitMinutes)) {
            if (!queue.awaitingRetry(orderId)) {
                queue.enqueue(orderId);
            }
        }
    }
}
