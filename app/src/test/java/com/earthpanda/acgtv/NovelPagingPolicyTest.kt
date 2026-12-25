package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class NovelPagingPolicyTest {
    @Test fun headerOrFooterDoesNotCountAsAVisiblePosterRow() {
        assertFalse(NovelPagingPolicy.nearEnd(18, -1))
        assertFalse(NovelPagingPolicy.nearEnd(36, 2))
        assertTrue(NovelPagingPolicy.nearEnd(36, 4))
    }
    @Test fun focusedBooksUseSixColumnsIncludingIncompleteLastRow() {
        assertFalse(NovelPagingPolicy.nearEnd(37, -1, 29))
        assertTrue(NovelPagingPolicy.nearEnd(37, -1, 30))
        assertTrue(NovelPagingPolicy.nearEnd(37, -1, 36))
        assertFalse(NovelPagingPolicy.nearEnd(0, 0, 0))
    }
}
