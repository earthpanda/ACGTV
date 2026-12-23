package com.earthpanda.acgtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicDetailParserTest {
    private fun sample(optionTitle: String) = """
        <select class="site-selector" data-kind="publication"><option value="/p/one">$optionTitle</option></select>
        <h4><a href="/author/a">作者甲</a></h4>
        <div id="site-manga__tab-pane-all"><a class="site-manga-thumbnail__link" href="/p/one">
        <span class="text-center">第一话<span/></a></div>
        <div id="site-manga__tab-pane-issue"></div>
    """.trimIndent()

    @Test fun validatedCompactDirectoryIsUsedWhenItMatchesTheFullDirectory() {
        val result = parseComicDetail(sample("第一话"), "https://dogemanga.com/m/test")
        assertTrue(result.fastPath)
        assertEquals("作者甲", result.authors)
        assertEquals(listOf(Chapter("https://dogemanga.com/p/one", "第一话")), result.chapters)
    }

    @Test fun mismatchFallsBackToVisibleDirectory() {
        val result = parseComicDetail(sample("不同标题"), "https://dogemanga.com/m/test")
        assertFalse(result.fastPath)
        assertEquals(listOf(Chapter("https://dogemanga.com/p/one", "第一话")), result.chapters)
    }

    @Test fun compactDirectoryDecodesHtmlEntities() {
        val html = sample("第一话").replace("第一话", "第一话 &amp; 后记")
        val result = parseComicDetail(html, "https://dogemanga.com/m/test")
        assertTrue(result.fastPath)
        assertEquals("第一话 & 后记", result.chapters.single().title)
    }

    @Test fun extractsOnlyDirectoryLinksAndAuthorsInOrder() {
        val html = """
            <h4><span><a href="/author/a">作者甲</a></span> <a href="/author/b">作者乙</a></h4>
            <a class="site-manga-thumbnail__link" href="/p/outside">外部条目</a>
            <div id="site-manga__tab-pane-all">
              <a class="site-manga-thumbnail__link" href="/p/one"><span>第一话</span></a>
              <a class="site-manga-thumbnail__link" href="https://dogemanga.com/p/two">第二话</a>
              <a class="site-manga-thumbnail__link" href="https://other.example/p/no">不应加入</a>
              <a class="site-manga-thumbnail__link">缺少地址</a>
            </div>
        """.trimIndent()
        val result = parseComicDetail(html, "https://dogemanga.com/m/test")
        assertEquals("作者甲 / 作者乙", result.authors)
        assertEquals(listOf("第一话", "第二话"), result.chapters.map { it.title })
        assertEquals(listOf("https://dogemanga.com/p/one", "https://dogemanga.com/p/two"), result.chapters.map { it.id })
    }
}
