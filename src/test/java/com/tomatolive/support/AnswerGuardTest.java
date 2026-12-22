package com.tomatolive.support;

import com.tomatolive.orders.OrderStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerGuardTest {
    @Test
    void acceptsAnAnswerThatNamesTheRealStatus() {
        assertFalse(AnswerGuard.contradicts("Your order is READY and waiting for a rider.", OrderStatus.READY));
        assertFalse(AnswerGuard.contradicts("A rider is on the way, no status words here.", OrderStatus.PICKED_UP));
    }

    @Test
    void rejectsAnAnswerThatNamesAnotherStatus() {
        assertTrue(AnswerGuard.contradicts("Your order is DELIVERED.", OrderStatus.READY));
        assertTrue(AnswerGuard.contradicts("It is READY and will be PICKED_UP soon.", OrderStatus.READY));
    }

    @Test
    void doesNotMatchInsideOtherWords() {
        assertFalse(AnswerGuard.contradicts("The READYMADE meal is READY.", OrderStatus.READY));
    }
}
