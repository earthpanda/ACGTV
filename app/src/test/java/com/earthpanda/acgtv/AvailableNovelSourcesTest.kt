package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class AvailableNovelSourcesTest {
    @Test fun removedSourceKeepsItsStoredIdentityButCannotBeRequested() {
        assertEquals(NovelSource.KANA, NovelSource.valueOf("KANA"))
        assertFalse(NovelSource.KANA.enabled)
        assertEquals(listOf(NovelSource.LINOVEL), NovelSource.entries.filter { it.enabled })
    }
    @Test fun selectorTracksAvailableSourcesForEachMedia() {
        assertEquals(listOf(SearchSource.LINOVEL), SearchSource.forMedia(SearchMedia.NOVEL))
        assertFalse(SearchState(media = SearchMedia.NOVEL, source = SearchSource.LINOVEL).hasSourceChoices)
        assertTrue(SearchState(media = SearchMedia.COMIC).hasSourceChoices)
    }
}
