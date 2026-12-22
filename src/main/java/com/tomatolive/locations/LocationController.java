package com.tomatolive.locations;

import com.tomatolive.auth.AuthUser;
import com.tomatolive.auth.Role;
import com.tomatolive.common.ApiException;
import com.tomatolive.common.Geo;
import com.tomatolive.tracking.LiveState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
public class LocationController {
    private final RiderLocationStore store;
    private final LiveState live;

    public LocationController(RiderLocationStore store, LiveState live) {
        this.store = store;
        this.live = live;
    }

    public record LocationRequest(@NotNull Double lat, @NotNull Double lng) {}

    @PostMapping("/api/riders/{id}/location")
    Map<String, Object> update(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                               @Valid @RequestBody LocationRequest request) {
        if (!user.isAdmin() && !user.is(Role.RIDER, id)) {
            throw ApiException.forbidden();
        }
        if (!Geo.validPosition(request.lat(), request.lng())) {
            throw ApiException.badRequest("lat or lng is out of range");
        }
        LiveState.Position position = store.record(id, request.lat(), request.lng());
        live.broadcastLocation(id, position);
        return Map.of("status", "ok", "updated_at", position.updatedAt());
    }
}
