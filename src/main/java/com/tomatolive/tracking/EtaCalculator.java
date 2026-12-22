package com.tomatolive.tracking;

import com.tomatolive.common.Geo;
import com.tomatolive.orders.OrderStatus;

/** Haversine distance at 25 km/h plus fixed buffers. */
public final class EtaCalculator {
    static final long PREP_SECONDS = 900;
    static final long ASSIGN_SECONDS = 300;
    static final long HANDOVER_SECONDS = 120;
    static final long DROPOFF_SECONDS = 60;

    private EtaCalculator() {}

    /** Returns null for cancelled orders. Rider coordinates may be null. */
    public static Long etaSeconds(OrderStatus status, Double riderLat, Double riderLng,
                                  double pickupLat, double pickupLng, double dropoffLat, double dropoffLng) {
        boolean hasRider = riderLat != null && riderLng != null;
        long leg = Geo.travelSeconds(Geo.haversineKm(pickupLat, pickupLng, dropoffLat, dropoffLng));
        return switch (status) {
            case CANCELLED -> null;
            case DELIVERED -> 0L;
            case PICKED_UP -> DROPOFF_SECONDS + (hasRider
                    ? Geo.travelSeconds(Geo.haversineKm(riderLat, riderLng, dropoffLat, dropoffLng))
                    : leg);
            case PLACED, ACCEPTED, READY -> {
                long approach = hasRider
                        ? Geo.travelSeconds(Geo.haversineKm(riderLat, riderLng, pickupLat, pickupLng))
                        : ASSIGN_SECONDS;
                long prep = status == OrderStatus.READY ? 0 : PREP_SECONDS;
                yield Math.max(prep, approach) + HANDOVER_SECONDS + leg;
            }
        };
    }
}
