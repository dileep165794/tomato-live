package com.tomatolive.tracking;

import com.tomatolive.auth.AuthUser;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
public class TrackingController {
    private final TrackingGateway gateway;

    public TrackingController(TrackingGateway gateway) {
        this.gateway = gateway;
    }

    @GetMapping(value = "/api/orders/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter track(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id) {
        return gateway.subscribe(user, id);
    }
}
