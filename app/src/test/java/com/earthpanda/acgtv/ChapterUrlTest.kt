package com.earthpanda.acgtv

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterUrlTest {
    private val base = "https://dogemanga.com/m/example?l=en".toHttpUrl()

    @Test fun resolvesSourceUrlsWithoutChangingTheirMeaning() {
        assertEquals("https://dogemanga.com/p/abc?l=en", resolveChapterUrl("https://dogemanga.com/p/abc?l=en", base))
        assertEquals("https://dogemanga.com/p/abc?l=en", resolveChapterUrl("/p/abc?l=en", base))
        assertEquals("https://dogemanga.com/m/abc", resolveChapterUrl("abc", base))
    }

    @Test fun rejectsOtherHostsAndSchemes() {
        assertNull(resolveChapterUrl("https://other.example/p/abc", base))
        assertNull(resolveChapterUrl("//other.example/p/abc", base))
        assertNull(resolveChapterUrl("http://dogemanga.com/p/abc", base))
    }
}
