package com.tomatolive.auth;

import com.tomatolive.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

/** Sign-in for the three demo accounts. Disabled (404) when DEMO_PASSWORD is blank. */
@RestController
public class DemoLoginController {
    private static final Map<String, Account> ACCOUNTS = Map.of(
            "demo-customer", new Account(UUID.fromString("00000000-0000-4000-8000-000000000001"), Role.CUSTOMER),
            "demo-restaurant", new Account(UUID.fromString("00000000-0000-4000-8000-000000000002"), Role.RESTAURANT),
            "demo-rider", new Account(UUID.fromString("00000000-0000-4000-8000-000000000003"), Role.RIDER));

    private final JwtService jwt;
    private final byte[] password;

    public DemoLoginController(JwtService jwt, @Value("${app.demo.password}") String password) {
        this.jwt = jwt;
        this.password = password.getBytes(StandardCharsets.UTF_8);
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}

    public record LoginResponse(UUID id, Role role, String token) {}

    private record Account(UUID id, Role role) {}

    @PostMapping("/api/auth/login")
    LoginResponse login(@Valid @RequestBody LoginRequest request) {
        if (password.length == 0) {
            throw ApiException.notFound("Resource");
        }
        Account account = ACCOUNTS.get(request.username());
        if (account == null
                || !MessageDigest.isEqual(password, request.password().getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Wrong username or password");
        }
        return new LoginResponse(account.id(), account.role(), jwt.mint(account.id(), account.role()));
    }
}
