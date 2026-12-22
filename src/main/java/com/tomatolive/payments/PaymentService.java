package com.tomatolive.payments;

import com.fasterxml.jackson.databind.JsonNode;
import com.tomatolive.common.ApiException;
import com.tomatolive.orders.Order;
import com.tomatolive.orders.OrderEvent;
import com.tomatolive.orders.OrderEventRepository;
import com.tomatolive.orders.OrderRepository;
import com.tomatolive.orders.PaymentStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class PaymentService {
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final ProcessedWebhookRepository processed;
    private final OrderRepository orders;
    private final OrderEventRepository events;

    public PaymentService(ProcessedWebhookRepository processed, OrderRepository orders, OrderEventRepository events) {
        this.processed = processed;
        this.orders = orders;
        this.events = events;
    }

    /** One transaction: a failure after claiming the event id releases it, so the provider can retry. */
    @Transactional
    public void process(JsonNode event) {
        String eventId = event.path("id").asText("");
        String type = event.path("type").asText("");
        if (eventId.isBlank() || eventId.length() > 200 || type.isBlank() || type.length() > 80) {
            throw ApiException.badRequest("Webhook body requires id and type");
        }
        if (processed.claim(eventId, type) == 0) {
            throw ApiException.conflict("WEBHOOK_REPLAYED", "Event " + eventId + " was already processed");
        }
        if (!type.equals("payment.succeeded") && !type.equals("payment.failed")) {
            return;
        }
        UUID orderId;
        try {
            orderId = UUID.fromString(event.path("data").path("order_id").asText(""));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("data.order_id must be a UUID");
        }
        Order order = orders.lockById(orderId).orElseThrow(() -> ApiException.notFound("Order"));

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("event_id", eventId);
        JsonNode amount = event.path("data").path("amount");
        if (amount.isNumber()) {
            BigDecimal paid = amount.decimalValue();
            metadata.put("amount", paid);
            if (paid.compareTo(order.getTotal()) != 0) {
                // The spec does not ask for rejection, so record it for reconciliation.
                metadata.put("amount_mismatch", true);
                log.warn("Payment {} amount {} differs from order {} total {}", eventId, paid, orderId, order.getTotal());
            }
        }
        if (type.equals("payment.succeeded")) {
            order.setPaymentStatus(PaymentStatus.PAID);
            events.save(new OrderEvent(orderId, "PAYMENT_SUCCEEDED", metadata));
        } else if (order.getPaymentStatus() != PaymentStatus.PAID) {
            order.setPaymentStatus(PaymentStatus.FAILED);
            events.save(new OrderEvent(orderId, "PAYMENT_FAILED", metadata));
        }
    }
}
