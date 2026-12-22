package com.tomatolive.support;

import com.tomatolive.orders.OrderStatus;
import com.tomatolive.orders.PaymentStatus;

import java.time.Duration;
import java.time.Instant;

/** Deterministic rules: the same facts always give the same label. */
public final class DelayClassifier {
    static final Duration ACCEPT_SLA = Duration.ofMinutes(5);
    static final Duration PREP_SLA = Duration.ofMinutes(20);
    static final Duration PICKUP_SLA = Duration.ofMinutes(15);
    static final Duration TRANSIT_GRACE = Duration.ofMinutes(10);

    private DelayClassifier() {}

    public record Facts(OrderStatus status, PaymentStatus paymentStatus, boolean riderAssigned,
                        Instant placedAt, Instant paidAt, Instant acceptedAt, Instant readyAt,
                        Instant pickedUpAt, Instant deliveredAt, long expiredOffers,
                        boolean noRiderRecorded, long expectedTransitSeconds) {}

    public static DelayClassification classify(Facts f, Instant now) {
        return switch (f.status()) {
            case CANCELLED -> DelayClassification.ON_TIME;
            case PLACED -> {
                if (f.paymentStatus() != PaymentStatus.PAID) {
                    yield DelayClassification.PAYMENT_PENDING;
                }
                Instant since = f.paidAt() != null ? f.paidAt() : f.placedAt();
                yield over(since, now, ACCEPT_SLA)
                        ? DelayClassification.RESTAURANT_ACCEPT_DELAY : DelayClassification.ON_TIME;
            }
            case ACCEPTED -> over(f.acceptedAt(), now, PREP_SLA)
                    ? DelayClassification.RESTAURANT_PREP_DELAY : DelayClassification.ON_TIME;
            case READY -> {
                if (!f.riderAssigned()) {
                    if (f.expiredOffers() > 0) {
                        yield DelayClassification.RIDER_OFFER_TIMEOUT;
                    }
                    yield f.noRiderRecorded()
                            ? DelayClassification.NO_RIDER_AVAILABLE : DelayClassification.ON_TIME;
                }
                yield over(f.readyAt(), now, PICKUP_SLA)
                        ? DelayClassification.TRANSIT_DELAY : DelayClassification.ON_TIME;
            }
            case PICKED_UP -> over(f.pickedUpAt(), now, transitLimit(f))
                    ? DelayClassification.TRANSIT_DELAY : DelayClassification.ON_TIME;
            case DELIVERED -> f.pickedUpAt() != null && f.deliveredAt() != null
                    && over(f.pickedUpAt(), f.deliveredAt(), transitLimit(f))
                    ? DelayClassification.TRANSIT_DELAY : DelayClassification.ON_TIME;
        };
    }

    private static Duration transitLimit(Facts f) {
        return Duration.ofSeconds(f.expectedTransitSeconds()).plus(TRANSIT_GRACE);
    }

    private static boolean over(Instant since, Instant now, Duration limit) {
        return since != null && Duration.between(since, now).compareTo(limit) > 0;
    }
}
