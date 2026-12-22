package com.tomatolive.payments;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedWebhookRepository extends JpaRepository<ProcessedWebhook, String> {
    /** Returns 0 for a replay. A concurrent duplicate blocks until the first transaction finishes. */
    @Modifying
    @Query(value = "INSERT INTO processed_webhooks (event_id, event_type, processed_at) "
            + "VALUES (:eventId, :eventType, now()) ON CONFLICT (event_id) DO NOTHING", nativeQuery = true)
    int claim(@Param("eventId") String eventId, @Param("eventType") String eventType);
}
