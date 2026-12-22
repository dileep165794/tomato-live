package com.tomatolive.support;

import com.tomatolive.auth.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class SupportController {
    private final SupportService service;

    public SupportController(SupportService service) {
        this.service = service;
    }

    public record AskRequest(@NotNull UUID orderId, @NotBlank @Size(max = 1000) String question) {}

    @PostMapping("/api/support/ask")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    SupportService.SupportAnswer ask(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AskRequest request) {
        return service.ask(user, request.orderId(), request.question());
    }
}
