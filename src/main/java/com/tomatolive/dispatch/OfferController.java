package com.tomatolive.dispatch;

import com.tomatolive.auth.AuthUser;
import com.tomatolive.auth.Role;
import com.tomatolive.common.ApiException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/riders/{id}/offers")
public class OfferController {
    private final OfferService service;

    private final DispatchService dispatch;

    public OfferController(OfferService service, DispatchService dispatch) {
        this.service = service;
        this.dispatch = dispatch;
    }

    @GetMapping
    Map<String, List<OfferService.OfferRef>> list(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id) {
        requireSelf(user, id);
        return Map.of("offers", service.activeOffers(id));
    }

    @PostMapping("/{offerId}/accept")
    OfferService.Accepted accept(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                                 @PathVariable UUID offerId) {
        requireSelf(user, id);
        try {
            return service.accept(id, offerId);
        } catch (ApiException e) {
            // accept() has rolled back by now, so releasing runs in its own transaction.
            if (e.code().equals("RIDER_CAPACITY_EXCEEDED") || e.code().equals("BATCH_NOT_COMPATIBLE")) {
                dispatch.release(offerId);
            }
            throw e;
        }
    }

    private static void requireSelf(AuthUser user, UUID riderId) {
        if (!user.isAdmin() && !user.is(Role.RIDER, riderId)) {
            throw ApiException.forbidden();
        }
    }
}
