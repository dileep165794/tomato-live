package com.tomatolive.orders;

import com.tomatolive.tracking.LiveState;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class OrderDtos {
    private OrderDtos() {}

    /** pickup_* default to the restaurant's location and dropoff_* to the customer's. */
    public record CreateOrderRequest(
            @NotNull UUID restaurantId,
            UUID customerId,
            @DecimalMin("0.00") @DecimalMax("99999999.99") @Digits(integer = 8, fraction = 2) BigDecimal total,
            @Size(max = 100) List<Map<String, Object>> items,
            Double pickupLat, Double pickupLng,
            Double dropoffLat, Double dropoffLng) {}

    public record StatusRequest(@NotNull OrderStatus status) {}

    public record OrderView(
            UUID id, OrderStatus status, BigDecimal total, PaymentStatus paymentStatus,
            UUID customerId, UUID restaurantId, UUID riderId,
            Long etaSeconds, LiveState.Position riderLocation,
            Instant placedAt, Instant acceptedAt, Instant readyAt, Instant pickedUpAt,
            Instant deliveredAt, Instant cancelledAt, Instant updatedAt) {

        public static OrderView of(Order o, LiveState.Snapshot live) {
            return new OrderView(o.getId(), o.getStatus(), o.getTotal(), o.getPaymentStatus(),
                    o.getCustomerId(), o.getRestaurantId(), o.getRiderId(),
                    live.etaSeconds(), live.riderLocation(),
                    o.getPlacedAt(), o.getAcceptedAt(), o.getReadyAt(), o.getPickedUpAt(),
                    o.getDeliveredAt(), o.getCancelledAt(), o.getUpdatedAt());
        }
    }
}
