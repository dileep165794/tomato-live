package com.tomatolive.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_offers")
public class DispatchOffer implements Persistable<UUID> {
    @Id private UUID id;
    @Column(name = "order_id") private UUID orderId;
    @Column(name = "rider_id") private UUID riderId;
    @Enumerated(EnumType.STRING) private OfferStatus status;
    @Column(name = "expires_at") private Instant expiresAt;
    @Column(name = "created_at") private Instant createdAt;

    @Transient private boolean isNew;

    protected DispatchOffer() {}

    public DispatchOffer(UUID orderId, UUID riderId, long ttlSeconds) {
        this.id = UUID.randomUUID();
        this.isNew = true;
        this.orderId = orderId;
        this.riderId = riderId;
        this.status = OfferStatus.PENDING;
        this.createdAt = Instant.now();
        this.expiresAt = createdAt.plusSeconds(ttlSeconds);
    }

    @PostLoad
    @PostPersist
    void markStored() { isNew = false; }

    @Override public boolean isNew() { return isNew; }
    @Override public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public UUID getRiderId() { return riderId; }
    public OfferStatus getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }
}
