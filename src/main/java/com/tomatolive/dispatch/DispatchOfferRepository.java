package com.tomatolive.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, UUID> {

    List<DispatchOffer> findByRiderIdAndStatusAndExpiresAtAfterOrderByCreatedAt(
            UUID riderId, OfferStatus status, Instant now);

    List<DispatchOffer> findByOrderIdOrderByCreatedAt(UUID orderId);

    boolean existsByOrderIdAndStatus(UUID orderId, OfferStatus status);

    @Query(value = "SELECT id FROM dispatch_offers WHERE status = 'PENDING' AND expires_at <= now() "
            + "ORDER BY expires_at LIMIT 500", nativeQuery = true)
    List<UUID> findExpiredPendingIds();

    // clock_timestamp(), not now(): time spent waiting for a lock must count against the offer.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE dispatch_offers SET status = 'ACCEPTED' WHERE id = :offerId AND rider_id = :riderId "
            + "AND status = 'PENDING' AND expires_at > clock_timestamp()", nativeQuery = true)
    int accept(@Param("offerId") UUID offerId, @Param("riderId") UUID riderId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE dispatch_offers SET status = 'REJECTED' WHERE id = :offerId AND status = 'PENDING'",
            nativeQuery = true)
    int reject(@Param("offerId") UUID offerId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE dispatch_offers SET status = 'EXPIRED' WHERE id = :offerId AND status = 'PENDING' "
            + "AND expires_at <= clock_timestamp()", nativeQuery = true)
    int expire(@Param("offerId") UUID offerId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE dispatch_offers SET status = 'CANCELLED' WHERE order_id = :orderId "
            + "AND status = 'PENDING' AND id <> :keepId", nativeQuery = true)
    int cancelOthers(@Param("orderId") UUID orderId, @Param("keepId") UUID keepId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE dispatch_offers SET status = 'EXPIRED' WHERE order_id = :orderId "
            + "AND status = 'PENDING'", nativeQuery = true)
    int expirePendingForOrder(@Param("orderId") UUID orderId);
}
