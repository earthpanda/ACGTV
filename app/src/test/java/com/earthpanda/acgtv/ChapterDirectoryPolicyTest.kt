package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class ChapterDirectoryPolicyTest {
    @Test fun ascendingSourcesDisplayLatestWithoutChangingReadingOrder() {
        val chapters = listOf("beginning", "middle", "latest")
        assertEquals(listOf("latest", "middle", "beginning"), ChapterDirectoryPolicy.newestFirst(chapters))
        assertEquals(listOf("beginning", "middle", "latest"), chapters)
    }
    @Test fun descendingSourcesKeepTheirExistingLatestFirstOrder() {
        val chapters = listOf("latest", "middle", "beginning")
        assertSame(chapters, ChapterDirectoryPolicy.newestFirst(chapters, oldestFirst = false))
        assertTrue(ChapterDirectoryPolicy.newestFirst(emptyList<String>()).isEmpty())
    }
    @Test fun initialVolumeUsesLatestEvenWhenProgressIsInAnEarlierVolume() {
        val volumes = listOf(NovelVolume("first", emptyList()), NovelVolume("latest", emptyList()))
        assertEquals(1, ChapterDirectoryPolicy.latestVolume(volumes))
        assertEquals(0, ChapterDirectoryPolicy.latestVolume(emptyList()))
    }
}
