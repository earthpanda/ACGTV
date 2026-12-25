package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class NovelParserTest {
    @Test fun filteredTitlesDoNotRemoveAnUpstreamNextPage() {
        val html = """<div class="rank-book"><a class="book-name" href="/book/12.html">回复术士的重启人生</a></div>
            <a href="?page=2">下一页</a>"""
        val page = NovelParser.list(NovelSource.LINOVEL, html, "https://www.linovel.net/cat/-1.html", 1)
        assertTrue(page.books.isEmpty())
        assertEquals(2, page.next)
    }
    @Test fun catalogIgnoresAdvertisementsAndKeepsRealPagination() {
        val html = """<div class="rank-book"><div class="book-cover"><img src="/cover.jpg"></div>
            <a class="book-name" href="/book/12.html">故事甲</a><div class="book-extra">作者甲 丨 昨天</div></div>
            <div class="rank-book"><div>广告</div></div><a href="?page=2">下一页</a>"""
        val result = NovelParser.list(NovelSource.LINOVEL, html, "https://www.linovel.net/cat/-1.html", 1)
        assertEquals(listOf("12"), result.books.map { it.id }); assertEquals("作者甲", result.books.single().author)
        assertEquals("https://www.linovel.net/cover.jpg", result.books.single().cover); assertEquals(2, result.next)
    }
    @Test fun secondSourceChildCategoryKeepsParentGenreMetadata() {
        val html = """<div data-info="20">1###故事乙###https://c.8kana.com/a.jpg###烧脑###作者乙###1###2###3###4###5###简介</div>
            <div data-info="advertisement">广告</div>
            <div class="PageIn"><a page="2">下一页</a></div>"""
        val result = NovelParser.list(NovelSource.KANA, html, "https://www.8kana.com/www/index/stack", 1, "3:305")
        assertEquals(listOf("20"), result.books.map { it.id }); assertEquals(2, result.next)
        assertEquals(listOf("烧脑"), result.books.single().tags)
    }
    @Test fun searchUsesResultCardInsteadOfNavigationOrReadingButton() {
        val html = """<div class="results_details1"><a href="/book/22.html"><img src="/cover.jpg"></a>
            <a class="results_del_R_bookname" href="/book/22.html">目标书</a>
            <a class="results_del_R_writername">目标作者</a><a href="/book/22.html">开始阅读</a></div>"""
        val result = NovelParser.list(NovelSource.KANA, html, "https://www.8kana.com/www/search", 1)
        assertEquals(1, result.books.size); assertEquals("目标书", result.books.single().title)
        assertEquals("目标作者", result.books.single().author)
    }
    @Test fun searchExcludesShortArticlesAndUsesItsOwnPaginationContainer() {
        val html = """<div class="results_details1"><a class="results_del_R_bookname" href="/book/22.html">目标书</a></div>
            <div class="searchShortArticle"><ul><li><a href="/book/99.html">不是长篇小说</a></li></ul></div>
            <div class="informPageIn"><a page="2">下一页</a></div>"""
        val result = NovelParser.list(NovelSource.KANA, html, "https://www.8kana.com/www/search?keyword=sample&page=1", 1)
        assertEquals(listOf("22"), result.books.map { it.id }); assertEquals(2, result.next)
        val empty = NovelParser.list(NovelSource.KANA, "<li><a href='/book/99.html'>短篇</a></li>", "https://www.8kana.com/www/search", 1)
        assertTrue(empty.books.isEmpty()); assertNull(empty.next)
    }
    @Test fun volumeOrderAndHiddenChaptersRemainComplete() {
        val html = """<h1 class="book-title">作品</h1><div class="book-index-tab"><div class="section-list">
            <div class="section"><h2 class="volume-title">第一卷</h2><div class="chapter-list">
            <a href="/book/12/30.html">序</a><a href="/book/12/31.html" style="display:none">第二章</a></div></div>
            <div class="section"><h2 class="volume-title">第二卷</h2><div class="chapter-list"><a href="/book/12/32.html">第三章</a></div></div>
            </div></div>"""
        val detail = NovelParser.detail(NovelBook("12", "作品", "", "", NovelSource.LINOVEL), html)
        assertEquals(listOf("第一卷", "第二卷"), detail.volumes.map { it.title })
        assertEquals(listOf("序", "第二章", "第三章"), detail.chapters.map { it.title })
    }
    @Test fun chapterTextAndIllustrationsKeepTheirOrder() {
        val html = """<div class="article-text"><p>第一段 &amp; 内容</p><p><img src="/illustration.jpg"></p>
            <p>下一段<br>下一行</p><script>广告脚本</script></div><footer>请先登录</footer>"""
        val value = NovelParser.content(NovelSource.LINOVEL, html, "https://www.linovel.net/book/12/30.html")
        assertNull(value.restriction)
        assertEquals(listOf(NovelBlock.Text("第一段 & 内容"), NovelBlock.Image("https://www.linovel.net/illustration.jpg"),
            NovelBlock.Text("下一段"), NovelBlock.Text("下一行")), value.blocks)
    }
    @Test fun illustrationOnlyChapterIsNotAnEmptyFailure() {
        val value = NovelParser.content(NovelSource.KANA, """<div class="myContent"><img src="/a.jpg"></div>""", "https://www.8kana.com/read/1.html")
        assertEquals(listOf(NovelBlock.Image("https://www.8kana.com/a.jpg")), value.blocks)
    }
    @Test fun explicitAccessGateIsNotMistakenForChapterText() {
        val value = NovelParser.content(NovelSource.KANA, """<div class="vipContent">本章需要付费订阅</div>""", "https://www.8kana.com/read/1.html")
        assertTrue(value.blocks.isEmpty()); assertNotNull(value.restriction)
    }
}
