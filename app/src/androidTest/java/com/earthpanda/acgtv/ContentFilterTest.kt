package com.earthpanda.acgtv

import android.content.Intent
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ContentFilterTest {
    @Test fun blockedDetailsAndReadingNeverStartANetworkRequest() {
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor {
            requests.incrementAndGet()
            throw IOException("Unexpected request")
        }.build()
        val book = NovelBook("100", "回复术士的重启人生", "", "", NovelSource.LINOVEL)
        val novels = NovelRepository(requestClient = client)
        runBlocking {
            assertThrows(ContentBlockedException::class.java) { runBlocking { novels.detail(book) } }
            assertThrows(ContentBlockedException::class.java) {
                runBlocking { novels.content(book, NovelChapter("https://www.linovel.net/book/100/1.html", "第一章")) }
            }
            assertThrows(ContentBlockedException::class.java) {
                runBlocking { ComicRepository(client).detail(Comic("blocked", "我的英雄学院", "", "", Source.DOGE)) }
            }
        }
        assertEquals(0, requests.get())
    }

    @Test fun directNovelIntentRejectsBlockedTitlesButKeepsHaremTitles() {
        val safe = NovelBook("100", "后宫日常", "", "", NovelSource.LINOVEL)
        assertNotNull(Intent().putNovel(safe).novel())
        assertNull(Intent().putNovel(safe.copy(title = "回复术士的重启人生")).novel())
    }

    @Test fun anOldPreparedEditionCannotPublishBlockedCardsOrImages() {
        val safe = HomeWork("novel", "LINOVEL", "100", "后宫日常", "", "")
        val blocked = safe.copy(id = "101", title = "回复术士的重启人生")
        val imageKeys = mutableListOf<String>()
        val edition = HomeEdition(listOf(blocked, safe), 1L, blocked.key, null)
        val request = Bundle().apply { putInt("layout", 1); putInt("layoutWidthDp", 900); putInt("layoutHeightDp", 310) }
        val snapshot = HomeSnapshot.build(InstrumentationRegistry.getInstrumentation().targetContext, request, edition) {
            imageKeys.add(it.key); ""
        }.toString()
        assertFalse(snapshot.contains(blocked.title))
        assertFalse(imageKeys.contains(blocked.key))
        assertTrue(snapshot.contains(safe.title))
    }
}
