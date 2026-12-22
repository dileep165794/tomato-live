package com.tomatolive.orders;

import com.tomatolive.auth.AuthUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    ResponseEntity<OrderDtos.OrderView> create(@AuthenticationPrincipal AuthUser user,
                                               @RequestHeader("Idempotency-Key") String key,
                                               @Valid @RequestBody OrderDtos.CreateOrderRequest request) {
        OrderService.Created created = service.create(user, key, request);
        return ResponseEntity.status(created.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(service.view(user, created.order().getId()));
    }

    @GetMapping("/{id}")
    OrderDtos.OrderView get(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id) {
        return service.view(user, id);
    }

    @PostMapping("/{id}/status")
    OrderDtos.OrderView status(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                               @Valid @RequestBody OrderDtos.StatusRequest request) {
        service.transition(user, id, request.status());
        return service.view(user, id);
    }
}
