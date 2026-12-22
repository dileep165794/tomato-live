package com.tomatolive.orders;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderEventRepository extends JpaRepository<OrderEvent, Long> {
    List<OrderEvent> findByOrderIdOrderById(UUID orderId);
    Optional<OrderEvent> findFirstByOrderIdOrderByIdDesc(UUID orderId);
}
