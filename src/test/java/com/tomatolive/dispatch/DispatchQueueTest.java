package com.tomatolive.dispatch;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DispatchQueueTest {
    @Test
    void retriesStartQuickAndSlowDownToACap() {
        assertEquals(2000, DispatchQueue.retryDelayMillis(1));
        assertEquals(4000, DispatchQueue.retryDelayMillis(3));
        assertEquals(30000, DispatchQueue.retryDelayMillis(9));
        assertEquals(30000, DispatchQueue.retryDelayMillis(500));
        assertEquals(2000, DispatchQueue.retryDelayMillis(0));
    }

    @Test
    void delaysNeverShrink() {
        for (long attempt = 2; attempt < 30; attempt++) {
            assertTrue(DispatchQueue.retryDelayMillis(attempt) >= DispatchQueue.retryDelayMillis(attempt - 1));
        }
    }
}
