package com.tomatolive.orders;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "order_events")
public class OrderEvent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "order_id") private UUID orderId;
    @Column(name = "event_type") private String eventType;
    @JdbcTypeCode(SqlTypes.JSON) private Map<String, Object> metadata;
    @Column(name = "created_at") private Instant createdAt;

    protected OrderEvent() {}

    public OrderEvent(UUID orderId, String eventType, Map<String, Object> metadata) {
        this.orderId = orderId;
        this.eventType = eventType;
        this.metadata = metadata;
        this.createdAt = Instant.now();
    }

    public String getEventType() { return eventType; }
    public Map<String, Object> getMetadata() { return metadata; }
    public Instant getCreatedAt() { return createdAt; }
}
