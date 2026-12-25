package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class PaginationTriggerTest {
    @Test fun oneInteractionCannotChainPagesAfterAnAppend() {
        val trigger = PaginationTrigger()
        trigger.forward(false)
        assertTrue(trigger.consume())
        repeat(5) { assertFalse(trigger.consume()) }
    }
    @Test fun repeatsDuringLoadingDoNotQueueAnotherPage() {
        val trigger = PaginationTrigger()
        trigger.forward(false); assertTrue(trigger.consume())
        repeat(20) { trigger.forward(true) }
        assertFalse(trigger.consume())
        trigger.forward(false); assertTrue(trigger.consume())
    }
    @Test fun reversingOrLeavingPageCancelsPendingWork() {
        val trigger = PaginationTrigger()
        trigger.forward(false); trigger.cancel()
        assertFalse(trigger.consume())
    }
    @Test fun touchDirectionAndLoadingHaveTheSameRulesAsKeys() {
        val trigger = PaginationTrigger()
        trigger.touchStart(500f); trigger.touchMove(400f, false)
        assertTrue(trigger.consume())
        trigger.touchMove(300f, true); assertFalse(trigger.consume())
        trigger.touchMove(200f, false); trigger.touchMove(250f, false)
        assertFalse(trigger.consume())
        trigger.touchEnd(); trigger.touchMove(100f, false)
        assertFalse(trigger.consume())
    }
}
