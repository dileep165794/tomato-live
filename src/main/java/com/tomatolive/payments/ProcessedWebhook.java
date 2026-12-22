package com.tomatolive.payments;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "processed_webhooks")
public class ProcessedWebhook {
    @Id @Column(name = "event_id") private String eventId;
    @Column(name = "event_type") private String eventType;
    @Column(name = "processed_at") private Instant processedAt;

    protected ProcessedWebhook() {}
}
