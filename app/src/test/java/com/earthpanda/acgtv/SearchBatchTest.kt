package com.earthpanda.acgtv

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SearchBatchTest {
    private fun items(from: Int, to: Int) = (from..to).map { SearchEntry(comic = Comic("$it", "示例作品$it", "", "", Source.DOGE)) }

    @Test fun appendsFixedUpstreamPagesIntactWithoutDroppingResults() = runBlocking {
        val requests = mutableListOf<String?>()
        val first = nextSearchBatch(SearchBatch()) { cursor -> requests.add(cursor); SearchPage(items(1, 24), "next") }
        assertEquals(24, first.items.size)
        val second = nextSearchBatch(first) { cursor -> requests.add(cursor); SearchPage(items(25, 48), "last") }
        assertEquals(48, second.items.size)
        assertEquals(listOf(null, "next"), requests)
        val last = nextSearchBatch(second) { SearchPage(items(49, 50), null) }
        assertEquals(50, last.items.size); assertFalse(last.hasMore)
        assertEquals(50, last.items.map { it.key }.distinct().size)
    }
    @Test fun smallPagesDoNotTriggerExtraRequestsAndRepeatedCursorStops() = runBlocking {
        var requests = 0
        val first = nextSearchBatch(SearchBatch()) { cursor ->
            requests++
            if (cursor == null) SearchPage(items(1, 10), "second") else SearchPage(items(11, 20), "second")
        }
        assertEquals(10, first.items.size); assertTrue(first.hasMore); assertEquals(1, requests)
        val second = nextSearchBatch(first) { cursor -> assertEquals("second", cursor); SearchPage(items(11, 20), "second") }
        assertEquals(20, second.items.size); assertFalse(second.hasMore)
    }
    @Test fun duplicatePagesStopInsteadOfLoadingForever() = runBlocking {
        val first = nextSearchBatch(SearchBatch()) { SearchPage(items(1, 20), "second") }
        val second = nextSearchBatch(first) { SearchPage(items(1, 20), "third") }
        assertEquals(20, second.items.size); assertFalse(second.hasMore)
    }
    @Test fun failedFetchDoesNotConsumeItemsOrCursor() = runBlocking {
        val first = nextSearchBatch(SearchBatch()) { SearchPage(items(1, 24), "second") }
        try { nextSearchBatch(first) { throw java.io.IOException("sample failure") }; fail("expected failure") }
        catch (_: java.io.IOException) { }
        val retried = nextSearchBatch(first) { cursor -> assertEquals("second", cursor); SearchPage(items(25, 40), null) }
        assertEquals(40, retried.items.size); assertFalse(retried.hasMore)
    }
}
