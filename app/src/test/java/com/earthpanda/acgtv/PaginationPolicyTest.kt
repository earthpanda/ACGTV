package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class PaginationPolicyTest {
    private fun comic(id: String, source: Source = Source.DOGE) = Comic(id, id, "", "", source)

    @Test fun prefetchStartsTwoRowsBeforeEnd() {
        assertFalse(PaginationPolicy.nearEnd(8, 4))
        assertTrue(PaginationPolicy.nearEnd(8, 5))
        assertFalse(PaginationPolicy.nearEnd(8, -1))
        assertFalse(PaginationPolicy.nearEnd(0, 0))
    }

    @Test fun mergeKeepsOrderAndRetainsSameIdFromDifferentSources() {
        val existing = listOf(comic("a"), comic("b"))
        val page = listOf(comic("b"), comic("c"), comic("a", Source.KOMIIC))
        val result = PaginationPolicy.merge(existing, page, "next", setOf("current"))
        assertEquals(listOf("a", "b", "c", "a"), result.comics.map { it.id })
        assertEquals("next", result.next)
        assertFalse(result.noNewContent)
    }

    @Test fun repeatedCursorStopsAndDuplicateOnlyPageRequiresRetry() {
        val original = listOf(comic("a"))
        val repeated = PaginationPolicy.merge(original, original, "already-seen", setOf("already-seen"))
        assertNull(repeated.next)
        assertFalse(repeated.noNewContent)
        val noNew = PaginationPolicy.merge(original, original, "unseen", setOf("current"))
        assertEquals("unseen", noNew.next)
        assertTrue(noNew.noNewContent)
    }
}
