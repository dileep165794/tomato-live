package com.tomatolive.orders;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "orders")
public class Order {
    @Id private UUID id;
    @Column(name = "idempotency_key") private String idempotencyKey;
    @Column(name = "customer_id") private UUID customerId;
    @Column(name = "restaurant_id") private UUID restaurantId;
    @Column(name = "rider_id") private UUID riderId;
    @Enumerated(EnumType.STRING) private OrderStatus status;
    @Enumerated(EnumType.STRING) @Column(name = "payment_status") private PaymentStatus paymentStatus;
    @Column(precision = 10, scale = 2) private BigDecimal total;
    @Column(name = "pickup_lat") private double pickupLat;
    @Column(name = "pickup_lng") private double pickupLng;
    @Column(name = "dropoff_lat") private double dropoffLat;
    @Column(name = "dropoff_lng") private double dropoffLng;
    @JdbcTypeCode(SqlTypes.JSON) private List<Map<String, Object>> items;
    @Version private Long version;
    @Column(name = "placed_at") private Instant placedAt;
    @Column(name = "accepted_at") private Instant acceptedAt;
    @Column(name = "ready_at") private Instant readyAt;
    @Column(name = "picked_up_at") private Instant pickedUpAt;
    @Column(name = "delivered_at") private Instant deliveredAt;
    @Column(name = "cancelled_at") private Instant cancelledAt;
    @Column(name = "updated_at") private Instant updatedAt;

    protected Order() {}

    public Order(String idempotencyKey, UUID customerId, UUID restaurantId, BigDecimal total,
                 double pickupLat, double pickupLng, double dropoffLat, double dropoffLng,
                 List<Map<String, Object>> items) {
        this.id = UUID.randomUUID();
        this.idempotencyKey = idempotencyKey;
        this.customerId = customerId;
        this.restaurantId = restaurantId;
        this.total = total;
        this.pickupLat = pickupLat;
        this.pickupLng = pickupLng;
        this.dropoffLat = dropoffLat;
        this.dropoffLng = dropoffLng;
        this.items = items;
        this.status = OrderStatus.PLACED;
        this.paymentStatus = PaymentStatus.PENDING;
        this.placedAt = Instant.now();
        this.updatedAt = this.placedAt;
    }

    public void moveTo(OrderStatus next) {
        Instant now = Instant.now();
        status = next;
        updatedAt = now;
        switch (next) {
            case ACCEPTED -> acceptedAt = now;
            case READY -> readyAt = now;
            case PICKED_UP -> pickedUpAt = now;
            case DELIVERED -> deliveredAt = now;
            case CANCELLED -> cancelledAt = now;
            case PLACED -> throw new IllegalArgumentException("Orders cannot move back to PLACED");
        }
    }

    public void setPaymentStatus(PaymentStatus paymentStatus) {
        this.paymentStatus = paymentStatus;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public UUID getRestaurantId() { return restaurantId; }
    public UUID getRiderId() { return riderId; }
    public OrderStatus getStatus() { return status; }
    public PaymentStatus getPaymentStatus() { return paymentStatus; }
    public BigDecimal getTotal() { return total; }
    public double getPickupLat() { return pickupLat; }
    public double getPickupLng() { return pickupLng; }
    public double getDropoffLat() { return dropoffLat; }
    public double getDropoffLng() { return dropoffLng; }
    public List<Map<String, Object>> getItems() { return items; }
    public Instant getPlacedAt() { return placedAt; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public Instant getReadyAt() { return readyAt; }
    public Instant getPickedUpAt() { return pickedUpAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
