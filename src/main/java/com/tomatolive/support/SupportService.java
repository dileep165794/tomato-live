package com.tomatolive.support;

import com.tomatolive.auth.AuthUser;
import com.tomatolive.auth.Role;
import com.tomatolive.common.ApiException;
import com.tomatolive.common.Geo;
import com.tomatolive.orders.Order;
import com.tomatolive.orders.OrderEvent;
import com.tomatolive.orders.OrderEventRepository;
import com.tomatolive.orders.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SupportService {
    private static final Logger log = LoggerFactory.getLogger(SupportService.class);

    private final OrderRepository orders;
    private final OrderEventRepository events;
    private final SupportTools tools;
    private final LlmClient llm;

    public SupportService(OrderRepository orders, OrderEventRepository events, SupportTools tools, LlmClient llm) {
        this.orders = orders;
        this.events = events;
        this.tools = tools;
        this.llm = llm;
    }

    public record SupportAnswer(UUID orderId, String status, DelayClassification classification,
                                String answer, String source, List<String> toolsUsed) {}

    // Not @Transactional: a slow LLM call must not hold a database connection.
    public SupportAnswer ask(AuthUser user, UUID orderId, String question) {
        Order order = orders.findById(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        if (!user.isAdmin() && !user.is(Role.CUSTOMER, order.getCustomerId())) {
            throw ApiException.forbidden();
        }
        DelayClassification classification = classify(order);

        if (llm.enabled()) {
            try {
                String prompt = "Question about order " + orderId + ": " + question
                        + "\nThe operations classifier labels this order " + classification + ".";
                java.util.Set<String> used = new java.util.LinkedHashSet<>();
                String answer = llm.answer(prompt, SupportTools.NAMES, name -> {
                    used.add(name);
                    return run(name, order);
                });
                if (!used.isEmpty() && AnswerGuard.contradicts(answer, order.getStatus())) {
                    log.warn("Model named a status other than {}, using the deterministic answer", order.getStatus());
                } else if (!used.isEmpty()) {
                    return new SupportAnswer(orderId, order.getStatus().name(), classification, answer, "llm",
                            List.copyOf(used));
                }
                log.warn("Model answered without calling a tool, using the deterministic answer");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("LLM call interrupted");
            } catch (IOException | RuntimeException e) {
                log.warn("LLM unavailable, using the deterministic answer: {}", e.getMessage());
            }
        }
        return new SupportAnswer(orderId, order.getStatus().name(), classification,
                compose(order, classification), "deterministic", SupportTools.NAMES);
    }

    private Object run(String tool, Order order) {
        return switch (tool) {
            case "get_order_details" -> tools.getOrderDetails(order.getId());
            case "get_order_timeline" -> tools.getOrderTimeline(order.getId());
            case "get_rider_live_location" -> order.getStatus().isTerminal()
                    ? Map.of("available", false) : tools.getRiderLiveLocation(order.getRiderId());
            case "get_dispatch_attempts" -> tools.getDispatchAttempts(order.getId());
            default -> throw new IllegalArgumentException("Unknown tool " + tool);
        };
    }

    private DelayClassification classify(Order o) {
        List<OrderEvent> timeline = events.findByOrderIdOrderById(o.getId());
        Instant paidAt = timeline.stream().filter(e -> e.getEventType().equals("PAYMENT_SUCCEEDED"))
                .map(OrderEvent::getCreatedAt).findFirst().orElse(null);
        long expired = tools.getDispatchAttempts(o.getId()).stream()
                .filter(a -> "EXPIRED".equals(a.get("status"))).count();
        boolean noRider = timeline.stream().anyMatch(e -> e.getEventType().equals("NO_RIDER_AVAILABLE"));
        long transit = Geo.travelSeconds(Geo.haversineKm(
                o.getPickupLat(), o.getPickupLng(), o.getDropoffLat(), o.getDropoffLng()));
        return DelayClassifier.classify(new DelayClassifier.Facts(o.getStatus(), o.getPaymentStatus(),
                o.getRiderId() != null, o.getPlacedAt(), paidAt, o.getAcceptedAt(), o.getReadyAt(),
                o.getPickedUpAt(), o.getDeliveredAt(), expired, noRider, transit), Instant.now());
    }

    /** Built only from tool output, so it cannot state anything the data does not show. */
    private String compose(Order order, DelayClassification classification) {
        Map<String, Object> details = tools.getOrderDetails(order.getId());
        int attempts = tools.getDispatchAttempts(order.getId()).size();
        int recorded = tools.getOrderTimeline(order.getId()).size();
        Map<String, Object> rider = order.getStatus().isTerminal()
                ? Map.of("available", false) : tools.getRiderLiveLocation(order.getRiderId());

        StringBuilder out = new StringBuilder("Your order is ").append(details.get("status"))
                .append(" and payment is ").append(details.get("payment_status")).append(". ");
        out.append(switch (classification) {
            case PAYMENT_PENDING -> "It is waiting for payment to be confirmed. ";
            case RESTAURANT_ACCEPT_DELAY -> "The restaurant is taking longer than usual to accept it. ";
            case RESTAURANT_PREP_DELAY -> "The restaurant is taking longer than usual to prepare it. ";
            case RIDER_OFFER_TIMEOUT -> "A rider offer timed out, so we are looking for another rider. ";
            case NO_RIDER_AVAILABLE -> "No rider is available nearby yet and we keep searching. ";
            case TRANSIT_DELAY -> "Pickup or delivery is taking longer than expected. ";
            case ON_TIME -> "No delay is recorded. ";
        });
        if (Boolean.TRUE.equals(rider.get("available"))) {
            out.append("Your rider's location was updated ").append(rider.get("seconds_since_update"))
                    .append(" seconds ago. ");
        }
        Object eta = details.get("eta_seconds");
        if (eta instanceof Long seconds && seconds > 0) {
            out.append("Estimated time to delivery is about ").append(Math.max(1, Math.round(seconds / 60.0)))
                    .append(" minutes. ");
        }
        out.append("Records show ").append(recorded).append(" timeline events and ").append(attempts)
                .append(" rider offers.");
        return out.toString();
    }
}
