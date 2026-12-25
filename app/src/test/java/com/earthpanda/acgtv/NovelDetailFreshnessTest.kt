package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class NovelDetailFreshnessTest {
    @Test fun expiryAndClockRollbackRequireRefresh() {
        val book = NovelBook("12", "故事", "", "", NovelSource.LINOVEL)
        val cached = CachedNovelDetail(NovelDetail(book, emptyList()), 1_000_000L)
        assertTrue(cached.fresh(1_000_000L))
        assertTrue(cached.fresh(1_299_999L))
        assertFalse(cached.fresh(1_300_000L))
        assertFalse(cached.fresh(999_999L))
    }
    @Test fun directoryRetainsRestrictedEntriesAndExcludesOtherBooks() {
        val html = """<div class="book-index-tab"><div class="section-list"><div class="section">
            <h2 class="volume-title">卷一</h2><div class="chapter-list">
            <div class="chapter"><a href="/book/12/1.html">序</a></div>
            <div class="chapter"><a href="/book/12/2.html">二<span class="icon-lock"></span></a></div>
            <div class="chapter"><a href="/book/99/3.html">其他作品</a></div>
            <div class="chapter"><a href="/book/12/1.html">重复链接</a></div>
            </div></div></div></div>"""
        val value = NovelParser.detail(NovelBook("12", "故事", "", "", NovelSource.LINOVEL), html)
        assertEquals(listOf("序", "二"), value.chapters.map { it.title })
        assertEquals(listOf(false, true), value.chapters.map { it.restricted })
    }
}
