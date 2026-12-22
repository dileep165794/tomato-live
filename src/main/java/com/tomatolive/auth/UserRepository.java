package com.tomatolive.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE users SET active_order_count = active_order_count + 1 "
            + "WHERE id = :riderId AND active_order_count < capacity", nativeQuery = true)
    int incrementActiveOrders(@Param("riderId") UUID riderId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE users SET active_order_count = active_order_count - 1 "
            + "WHERE id = :riderId AND active_order_count > 0", nativeQuery = true)
    int decrementActiveOrders(@Param("riderId") UUID riderId);
}
