package com.tomatolive.orders;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    /** Every writer locks the order row first, then offers, then the rider, so writers cannot deadlock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> lockById(@Param("id") UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE orders SET rider_id = :riderId, updated_at = now(), version = version + 1 "
            + "WHERE id = :orderId AND rider_id IS NULL AND status = 'READY'", nativeQuery = true)
    int assignRider(@Param("orderId") UUID orderId, @Param("riderId") UUID riderId);

    @Query("select o from Order o where o.riderId = :riderId and o.status in "
            + "(com.tomatolive.orders.OrderStatus.READY, com.tomatolive.orders.OrderStatus.PICKED_UP)")
    List<Order> findActiveByRider(@Param("riderId") UUID riderId);

    @Query(value = "SELECT o.id FROM orders o WHERE o.status = 'READY' AND o.rider_id IS NULL AND NOT EXISTS "
            + "(SELECT 1 FROM dispatch_offers d WHERE d.order_id = o.id AND d.status = 'PENDING') "
            + "AND o.ready_at < now() - interval '30 seconds' "
            + "AND o.ready_at > now() - make_interval(mins => :maxWaitMinutes) "
            + "ORDER BY o.ready_at LIMIT 1000", nativeQuery = true)
    List<UUID> findUnofferedReadyOrders(@Param("maxWaitMinutes") int maxWaitMinutes);
}
