package com.tomatolive.dispatch;

import java.util.List;
import java.util.function.Predicate;

/**
 * Picks from candidates ordered nearest first. Normally the nearest eligible rider wins. During a surge a
 * rider who can batch the order wins over a nearer idle one, which keeps idle riders for other orders.
 */
final class RiderChoice {
    private RiderChoice() {}

    static <T> T pick(List<T> nearestFirst, Predicate<T> eligible, Predicate<T> busy, boolean surging) {
        if (surging) {
            for (T rider : nearestFirst) {
                if (busy.test(rider) && eligible.test(rider)) {
                    return rider;
                }
            }
        }
        return nearestFirst.stream().filter(eligible).findFirst().orElse(null);
    }
}
