package com.tomatolive.eval;

import com.tomatolive.auth.JwtService;
import com.tomatolive.auth.Role;
import com.tomatolive.auth.User;
import com.tomatolive.auth.UserRepository;
import com.tomatolive.common.ApiException;
import com.tomatolive.common.Geo;
import com.tomatolive.locations.RiderLocationStore;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Test-only actor factory. The route does not exist (404) unless ENABLE_EVAL_HOOKS=true. */
@RestController
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
public class EvalController {
    private final UserRepository users;
    private final JwtService jwt;
    private final RiderLocationStore locations;

    public EvalController(UserRepository users, JwtService jwt, RiderLocationStore locations) {
        this.users = users;
        this.jwt = jwt;
        this.locations = locations;
    }

    public record Point(@NotNull Double lat, @NotNull Double lng) {}

    public record ActorsRequest(@Min(0) @Max(1000) int riders, @Min(0) @Max(1000) int restaurants,
                                @Min(0) @Max(1000) int customers, @NotNull @Valid Point near,
                                @Min(1) @Max(20) Integer riderCapacity) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Actor(UUID id, String token, Integer capacity) {}

    public record ActorsResponse(List<Actor> riders, List<Actor> restaurants, List<Actor> customers) {}

    @PostMapping("/api/eval/actors")
    ActorsResponse create(@Valid @RequestBody ActorsRequest request) {
        if (!Geo.validPosition(request.near().lat(), request.near().lng())) {
            throw ApiException.badRequest("near is out of range");
        }
        int capacity = request.riderCapacity() == null ? 2 : request.riderCapacity();
        return new ActorsResponse(
                make(Role.RIDER, request.riders(), request.near(), capacity),
                make(Role.RESTAURANT, request.restaurants(), request.near(), capacity),
                make(Role.CUSTOMER, request.customers(), request.near(), capacity));
    }

    private List<Actor> make(Role role, int count, Point near, int capacity) {
        List<User> batch = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            double meters = random.nextDouble(100, 800);
            double bearing = random.nextDouble(0, 2 * Math.PI);
            // Clamp, because near the poles or the date line the offset can leave the valid map range.
            double lat = Math.max(-85.0, Math.min(85.0, near.lat() + meters * Math.cos(bearing) / 111_320.0));
            double lng = Math.max(-180.0, Math.min(180.0, near.lng() + meters * Math.sin(bearing)
                    / (111_320.0 * Math.max(0.01, Math.cos(Math.toRadians(near.lat()))))));
            batch.add(new User(role, role.name().toLowerCase() + "-" + (i + 1), lat, lng, capacity));
        }
        List<Actor> actors = new ArrayList<>(count);
        for (User user : users.saveAll(batch)) {
            if (role == Role.RIDER) {
                locations.record(user.getId(), user.getLat(), user.getLng());
            }
            actors.add(new Actor(user.getId(), jwt.mint(user.getId(), role),
                    role == Role.RIDER ? capacity : null));
        }
        return actors;
    }
}
