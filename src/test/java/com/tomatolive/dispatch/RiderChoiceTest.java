package com.tomatolive.dispatch;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RiderChoiceTest {
    private final List<String> nearestFirst = List.of("idle", "busy");
    private final Predicate<String> busy = "busy"::equals;

    @Test
    void normallyTheNearestEligibleRiderWins() {
        assertEquals("idle", RiderChoice.pick(nearestFirst, r -> true, busy, false));
    }

    @Test
    void duringASurgeABatchingRiderWins() {
        assertEquals("busy", RiderChoice.pick(nearestFirst, r -> true, busy, true));
    }

    @Test
    void duringASurgeAnIneligibleBusyRiderIsSkipped() {
        assertEquals("idle", RiderChoice.pick(nearestFirst, "idle"::equals, busy, true));
        assertNull(RiderChoice.pick(nearestFirst, r -> false, busy, true));
    }
}
