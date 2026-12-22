package com.tomatolive.orders;

import com.tomatolive.auth.AuthUser;
import com.tomatolive.auth.Role;
import com.tomatolive.common.ApiException;

public final class OrderAccess {
    private OrderAccess() {}

    public static void requireParticipant(AuthUser user, Order order) {
        if (user.isAdmin()
                || user.is(Role.CUSTOMER, order.getCustomerId())
                || user.is(Role.RESTAURANT, order.getRestaurantId())
                || (order.getRiderId() != null && user.is(Role.RIDER, order.getRiderId()))) {
            return;
        }
        throw ApiException.forbidden();
    }
}
