package com.tomatolive.orders;

import com.tomatolive.auth.AuthUser;
import com.tomatolive.auth.Role;
import com.tomatolive.auth.User;
import com.tomatolive.auth.UserRepository;
import com.tomatolive.common.AfterCommit;
import com.tomatolive.common.ApiException;
import com.tomatolive.common.Geo;
import com.tomatolive.dispatch.DispatchOfferRepository;
import com.tomatolive.dispatch.DispatchQueue;
import com.tomatolive.tracking.LiveState;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OrderService {
    private final OrderRepository orders;
    private final OrderEventRepository events;
    private final UserRepository users;
    private final DispatchOfferRepository offers;
    private final DispatchQueue queue;
    private final LiveState live;
    private final TransactionTemplate tx;

    public OrderService(OrderRepository orders, OrderEventRepository events, UserRepository users,
                        DispatchOfferRepository offers, DispatchQueue queue, LiveState live,
                        PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.events = events;
        this.users = users;
        this.offers = offers;
        this.queue = queue;
        this.live = live;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public record Created(Order order, boolean replayed) {}

    /** Deliberately not @Transactional: a unique-key violation must be catchable and followed by a fresh read. */
    public Created create(AuthUser user, String key, OrderDtos.CreateOrderRequest request) {
        if (key.isBlank() || key.length() > 200) {
            throw ApiException.badRequest("Idempotency-Key must be 1 to 200 characters");
        }
        UUID customerId = user.role() == Role.CUSTOMER ? user.id() : request.customerId();
        if (customerId == null) {
            throw ApiException.badRequest("customer_id is required when an admin creates an order");
        }
        // The key is scoped to the customer, so it can never reveal another customer's order.
        Order existing = orders.findByCustomerIdAndIdempotencyKey(customerId, key).orElse(null);
        if (existing != null) {
            return new Created(existing, true);
        }
        Order order = build(customerId, key, request);
        try {
            tx.executeWithoutResult(status -> {
                orders.saveAndFlush(order);
                events.save(new OrderEvent(order.getId(), "ORDER_PLACED", Map.of()));
            });
        } catch (DataIntegrityViolationException e) {
            Order winner = orders.findByCustomerIdAndIdempotencyKey(customerId, key).orElseThrow(() -> e);
            return new Created(winner, true);
        }
        return new Created(order, false);
    }

    private Order build(UUID customerId, String key, OrderDtos.CreateOrderRequest r) {
        User customer = users.findById(customerId).filter(u -> u.getRole() == Role.CUSTOMER)
                .orElseThrow(() -> ApiException.notFound("Customer"));
        User restaurant = users.findById(r.restaurantId()).filter(u -> u.getRole() == Role.RESTAURANT)
                .orElseThrow(() -> ApiException.notFound("Restaurant"));
        double[] pickup = point("pickup", r.pickupLat(), r.pickupLng(), restaurant);
        double[] dropoff = point("dropoff", r.dropoffLat(), r.dropoffLng(), customer);
        List<Map<String, Object>> items = r.items() == null ? List.of() : r.items();
        if (items.stream().anyMatch(java.util.Objects::isNull)) {
            throw ApiException.badRequest("items must not contain null entries");
        }
        BigDecimal total = r.total() != null ? r.total() : sum(items);
        return new Order(key, customerId, restaurant.getId(), total.setScale(2, RoundingMode.HALF_UP),
                pickup[0], pickup[1], dropoff[0], dropoff[1], items);
    }

    private static double[] point(String name, Double lat, Double lng, User fallback) {
        if ((lat == null) != (lng == null)) {
            throw ApiException.badRequest("Give both " + name + "_lat and " + name + "_lng, or neither");
        }
        Double a = lat != null ? lat : fallback.getLat();
        Double b = lng != null ? lng : fallback.getLng();
        if (a == null || b == null || !Geo.validPosition(a, b)) {
            throw ApiException.badRequest("A valid " + name + "_lat and " + name + "_lng are required");
        }
        return new double[]{a, b};
    }

    private static BigDecimal sum(List<Map<String, Object>> items) {
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> item : items) {
            if (!(item.get("price") instanceof Number price)) {
                throw ApiException.badRequest("Provide total, or a numeric price on every item");
            }
            int quantity = item.get("quantity") instanceof Number q ? q.intValue() : 1;
            if (quantity < 1 || price.doubleValue() < 0) {
                throw ApiException.badRequest("Item price and quantity must be positive");
            }
            total = total.add(new BigDecimal(price.toString()).multiply(BigDecimal.valueOf(quantity)));
        }
        if (items.isEmpty() || total.compareTo(new BigDecimal("99999999.99")) > 0) {
            throw ApiException.badRequest("Provide total, or items with prices");
        }
        return total;
    }

    public OrderDtos.OrderView view(AuthUser user, UUID orderId) {
        Order order = orders.findById(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        OrderAccess.requireParticipant(user, order);
        return OrderDtos.OrderView.of(order, live.snapshot(order));
    }

    @Transactional
    public Order transition(AuthUser user, UUID orderId, OrderStatus target) {
        Order order = orders.lockById(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        OrderAccess.requireParticipant(user, order);
        OrderStatus current = order.getStatus();
        if (!current.allowedNext().contains(target)) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION",
                    "Cannot transition order from " + current + " to " + target + " directly");
        }
        requireRole(user, order, target);
        if (target == OrderStatus.ACCEPTED && order.getPaymentStatus() != PaymentStatus.PAID) {
            throw ApiException.conflict("PAYMENT_REQUIRED", "Order must be paid before it can be accepted");
        }
        UUID riderId = order.getRiderId();
        if (target == OrderStatus.PICKED_UP && riderId == null) {
            throw ApiException.conflict("RIDER_NOT_ASSIGNED", "No rider is assigned to this order yet");
        }

        order.moveTo(target);
        orders.saveAndFlush(order);
        events.save(new OrderEvent(orderId, "STATUS_" + target, Map.of("from", current.name(), "by", user.role().name())));

        if (target == OrderStatus.CANCELLED) {
            offers.expirePendingForOrder(orderId);
        }
        if (target.isTerminal() && riderId != null) {
            users.decrementActiveOrders(riderId);
        }

        // The repository updates above clear the persistence context, so capture what Redis needs now.
        AfterCommit.run(() -> {
            if (target.isTerminal()) {
                if (riderId != null) {
                    live.unlinkRider(riderId, orderId);
                }
                queue.done(orderId);
            } else if (target == OrderStatus.PICKED_UP) {
                queue.done(orderId);
            }
            live.saveMeta(order);
            live.publish("STATUS_UPDATE", order);
            if (target == OrderStatus.READY) {
                queue.enqueue(orderId);
            }
        });
        return order;
    }

    private static void requireRole(AuthUser user, Order order, OrderStatus target) {
        if (user.isAdmin()) {
            return;
        }
        boolean allowed = switch (target) {
            case ACCEPTED, READY -> user.is(Role.RESTAURANT, order.getRestaurantId());
            case PICKED_UP, DELIVERED -> order.getRiderId() != null && user.is(Role.RIDER, order.getRiderId());
            case CANCELLED -> user.is(Role.CUSTOMER, order.getCustomerId())
                    || user.is(Role.RESTAURANT, order.getRestaurantId());
            case PLACED -> false;
        };
        if (!allowed) {
            throw ApiException.forbidden();
        }
    }
}
