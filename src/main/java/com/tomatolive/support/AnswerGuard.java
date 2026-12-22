package com.tomatolive.support;

import com.tomatolive.orders.OrderStatus;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A last check on model output: it may not name an order status other than the real one. */
final class AnswerGuard {
    private static final Pattern STATUS = Pattern.compile("\\b(PLACED|ACCEPTED|READY|PICKED_UP|DELIVERED|CANCELLED)\\b");

    private AnswerGuard() {}

    static boolean contradicts(String answer, OrderStatus actual) {
        Matcher m = STATUS.matcher(answer);
        while (m.find()) {
            if (!m.group(1).equals(actual.name())) {
                return true;
            }
        }
        return false;
    }
}
