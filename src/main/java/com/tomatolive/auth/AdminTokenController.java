package com.tomatolive.auth;

import com.tomatolive.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

/** Exchanges the operator's ADMIN_SECRET for an admin JWT. Disabled (404) when no secret is configured. */
@RestController
public class AdminTokenController {
    private final JwtService jwt;
    private final byte[] secret;

    public AdminTokenController(JwtService jwt, @Value("${app.admin.secret}") String secret) {
        if (!secret.isEmpty() && secret.length() < 16) {
            throw new IllegalStateException("ADMIN_SECRET must be at least 16 characters");
        }
        this.jwt = jwt;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/api/auth/admin-token")
    Map<String, String> token(@RequestHeader(value = "X-Admin-Secret", required = false) String given) {
        if (secret.length == 0) {
            throw ApiException.notFound("Resource");
        }
        if (given == null || !MessageDigest.isEqual(secret, given.getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.unauthorized("INVALID_ADMIN_SECRET", "Missing or wrong X-Admin-Secret");
        }
        return Map.of("token", jwt.mint(UUID.randomUUID(), Role.ADMIN));
    }
}
