package com.tomatolive.dispatch;

import com.tomatolive.common.Geo;
import com.tomatolive.orders.Order;
import com.tomatolive.orders.OrderStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Two orders share a route if nothing is picked up yet and both ends are close together. */
@Component
public class BatchRule {
    private final double pickupRadiusKm;
    private final double dropoffRadiusKm;

    public BatchRule(@Value("${app.dispatch.batch-radius-km}") double pickupRadiusKm,
                     @Value("${app.dispatch.batch-dropoff-radius-km}") double dropoffRadiusKm) {
        this.pickupRadiusKm = pickupRadiusKm;
        this.dropoffRadiusKm = dropoffRadiusKm;
    }

    public boolean sameRoute(Order current, Order next) {
        return current.getStatus() == OrderStatus.READY
                && Geo.haversineKm(current.getPickupLat(), current.getPickupLng(),
                        next.getPickupLat(), next.getPickupLng()) <= pickupRadiusKm
                && Geo.haversineKm(current.getDropoffLat(), current.getDropoffLng(),
                        next.getDropoffLat(), next.getDropoffLng()) <= dropoffRadiusKm;
    }
}
