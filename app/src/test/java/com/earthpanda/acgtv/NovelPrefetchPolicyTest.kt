package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class NovelPrefetchPolicyTest {
    private val chapters = (1..3).map { NovelChapter("https://example.test/chapter/$it", "第${it}章") }
    @Test fun prioritizesNextAndIncludesPrevious() {
        assertEquals(listOf(chapters[2], chapters[0]), NovelPrefetchPolicy.neighbors(chapters, chapters[1]))
    }
    @Test fun firstAndLastOnlyPrefetchAvailableNeighbor() {
        assertEquals(listOf(chapters[1]), NovelPrefetchPolicy.neighbors(chapters, chapters[0]))
        assertEquals(listOf(chapters[1]), NovelPrefetchPolicy.neighbors(chapters, chapters[2]))
    }
    @Test fun skipsRestrictedNeighborsAndUnknownCurrentChapter() {
        val value = listOf(chapters[0].copy(restricted = true), chapters[1], chapters[2].copy(restricted = true))
        assertTrue(NovelPrefetchPolicy.neighbors(value, chapters[1]).isEmpty())
        assertTrue(NovelPrefetchPolicy.neighbors(chapters, NovelChapter("missing", "未知章")).isEmpty())
    }
}
