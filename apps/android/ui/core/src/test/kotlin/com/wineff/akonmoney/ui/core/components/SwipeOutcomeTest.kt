package com.wineff.akonmoney.ui.core.components

import kotlin.test.Test
import kotlin.test.assertEquals

private const val SHORT = 0.3f
private const val JUST_UNDER = 0.49f
private const val HALF = 0.5f
private const val LONG = 0.8f
private const val HUGE_FLING = 50f
private const val SLOW = 0.2f

class SwipeOutcomeTest {
    @Test
    fun `the threshold is half the row width`() {
        assertEquals(HALF, SWIPE_DELETE_FRACTION)
    }

    @Test
    fun `a slow swipe past half the row deletes`() {
        assertEquals(SwipeOutcome.Delete, swipeOutcome(HALF, SLOW))
        assertEquals(SwipeOutcome.Delete, swipeOutcome(LONG, 0f))
    }

    @Test
    fun `a short swipe settles back however fast it is flung`() {
        assertEquals(SwipeOutcome.Settle, swipeOutcome(SHORT, 0f))
        assertEquals(SwipeOutcome.Settle, swipeOutcome(SHORT, HUGE_FLING))
        assertEquals(SwipeOutcome.Settle, swipeOutcome(JUST_UNDER, HUGE_FLING))
    }

    @Test
    fun `flinging back toward the start cancels a long swipe`() {
        assertEquals(SwipeOutcome.Settle, swipeOutcome(LONG, -HUGE_FLING))
        assertEquals(SwipeOutcome.Delete, swipeOutcome(LONG, -SLOW))
    }

    @Test
    fun `a drag the other way never deletes`() {
        assertEquals(SwipeOutcome.Settle, swipeOutcome(-LONG, 0f))
    }

    @Test
    fun `only clearly horizontal drags claim the row`() {
        assertEquals(true, claimsRow(dx = 20f, dy = 2f, slop = 8f))
        assertEquals(false, claimsRow(dx = 20f, dy = 15f, slop = 8f))
        assertEquals(false, claimsRow(dx = 5f, dy = 0f, slop = 8f))
        assertEquals(false, claimsRow(dx = 2f, dy = 30f, slop = 8f))
    }
}
