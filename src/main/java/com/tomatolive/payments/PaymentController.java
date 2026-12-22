package com.tomatolive.payments;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

@RestController
public class PaymentController {
    private final PaymentService service;
    private final ObjectMapper mapper;
    private final String secret;

    public PaymentController(PaymentService service, ObjectMapper mapper,
                             @Value("${app.payments.webhook-secret}") String secret) {
        if (secret.isBlank()) {
            throw new IllegalStateException("PAYMENT_WEBHOOK_SECRET must be set");
        }
        this.service = service;
        this.mapper = mapper;
        this.secret = secret;
    }

    @PostMapping("/api/payments/webhook")
    Map<String, String> webhook(@RequestHeader(value = "X-Signature", required = false) String signature,
                                @RequestBody(required = false) byte[] body) {
        byte[] raw = body == null ? new byte[0] : body;
        WebhookVerifier.verify(signature, raw, secret, Instant.now().getEpochSecond());
        JsonNode event;
        try {
            event = mapper.readTree(raw);
        } catch (IOException e) {
            throw ApiException.badRequest("Body is not valid JSON");
        }
        if (event == null || !event.isObject()) {
            throw ApiException.badRequest("Body must be a JSON object");
        }
        service.process(event);
        return Map.of("status", "ok");
    }
}
