package com.earthpanda.acgtv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.EventListener
import okhttp3.Connection
import okhttp3.Handshake
import okhttp3.Protocol
import android.os.SystemClock
import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class NovelSource(val label: String, val base: String) {
    LINOVEL("轻之文库", "https://www.linovel.net"),
    KANA("不可能的世界", "https://www.8kana.com");
    val enabled get() = this == LINOVEL
    fun bookUrl(id: String) = "$base/book/$id.html"
    val categories: List<NovelCategory> get() = if (this == LINOVEL) listOf(
        NovelCategory("-1", "全部"), NovelCategory("1", "幻想"), NovelCategory("2", "战斗"), NovelCategory("3", "恋爱"),
        NovelCategory("4", "异界"), NovelCategory("5", "搞笑"), NovelCategory("6", "日常"), NovelCategory("7", "校园"),
        NovelCategory("10", "科幻"), NovelCategory("11", "治愈"), NovelCategory("12", "超能力"),
    ) else listOf(
        NovelCategory("4:405", "轻小说"), NovelCategory("4:404", "同人"), NovelCategory("1:101", "超能"),
        NovelCategory("1:103", "游戏"), NovelCategory("1:104", "现实"), NovelCategory("2:201", "玄幻"),
        NovelCategory("2:202", "奇幻"), NovelCategory("2:203", "科幻"), NovelCategory("3:302", "悬疑"),
        NovelCategory("3:303", "智斗"), NovelCategory("3:305", "灵异"), NovelCategory("6:601", "新派武侠"), NovelCategory("6:602", "幻想神州"),
    )
}
data class NovelCategory(val id: String, val label: String)

data class NovelBook(val id: String, val title: String, val author: String, val cover: String,
                     val source: NovelSource, val tags: List<String> = emptyList(), val intro: String = "") {
    val key get() = "${source.name}:$id"
}
data class NovelChapter(val url: String, val title: String, val restricted: Boolean = false)
data class NovelVolume(val title: String, val chapters: List<NovelChapter>)
data class NovelDetail(val book: NovelBook, val volumes: List<NovelVolume>, val updated: String = "") {
    val chapters get() = volumes.flatMap { it.chapters }
}
data class NovelPage(val books: List<NovelBook>, val next: Int?)
sealed interface NovelBlock {
    data class Text(val value: String) : NovelBlock
    data class Image(val url: String) : NovelBlock
}
data class NovelContent(val blocks: List<NovelBlock>, val restriction: String? = null)

internal object NovelParser {
    fun checkResponse(html: String) {
        if (!html.trimStart().startsWith("{")) return
        val response = org.json.JSONObject(html)
        val code = response.optInt("code", 0)
        if (code < 0 || code == 429) {
            val message = response.optString("msg").ifBlank { "来源暂时无法提供搜索结果" }
            if (code == 429 || message.contains("过频") || message.contains("频繁")) throw SearchRateLimitException()
            throw IOException(message)
        }
    }
    private val bookId = Regex("/book/(\\d+)(?:\\.html)?(?:$|[?#])")
    private fun id(href: String) = bookId.find(href)?.groupValues?.get(1)
    private fun image(element: Element?): String = element?.let {
        listOf("data-src", "original", "src").firstNotNullOfOrNull { attr ->
            it.absUrl(attr).takeIf { address -> address.startsWith("https://") }
        }
    }.orEmpty()
    private fun restricted(element: Element) = element.hasClass("vip") || element.hasClass("locked") ||
        element.getAllElements().any { node ->
            node.hasClass("vip") || node.hasClass("lock") || node.hasClass("icon-lock") ||
                node.attr("title").let { it.contains("VIP", ignoreCase = true) || it.contains("付费") }
        }

    fun list(source: NovelSource, html: String, url: String, page: Int, category: String = source.categories.first().id): NovelPage {
        checkResponse(html)
        val doc = Jsoup.parse(html, url)
        val parsedBooks = if (source == NovelSource.LINOVEL) {
            doc.select(".rank-book, a.search-book").mapNotNull { row ->
                val link = row.selectFirst("a.book-name") ?: row.takeIf { it.tagName() == "a" } ?: return@mapNotNull null
                val identifier = id(link.attr("href")) ?: return@mapNotNull null
                val title = row.selectFirst(".book-name")?.text().orEmpty()
                if (title.isBlank()) return@mapNotNull null
                NovelBook(identifier, title, row.selectFirst(".book-extra")?.text().orEmpty().substringBefore('丨').trim(),
                    image(row.selectFirst(".book-cover img")), source, row.select(".book-tag").map { it.text() },
                    row.selectFirst(".book-intro")?.text().orEmpty())
            }
        } else {
            val isSearch = url.contains("/www/search")
            val metadata = if (isSearch) emptyList() else doc.select("[data-info]").mapNotNull { row ->
                val fields = row.text().split("###")
                if (fields.size < 5 || !row.attr("data-info").all(Char::isDigit) || fields[1].isBlank()) return@mapNotNull null
                NovelBook(row.attr("data-info"), fields[1], fields[4], fields[2].takeIf { it.startsWith("https://") }.orEmpty(),
                    source, listOf(fields[3]), fields.getOrNull(10).orEmpty())
            }
            val links = if (isSearch) doc.select(".results_details1 a.results_del_R_bookname[href]") else doc.select("a[href*=/book/]")
            if (metadata.isNotEmpty()) metadata else links.mapNotNull { link ->
                val identifier = id(link.attr("href")) ?: return@mapNotNull null
                val row = link.parents().firstOrNull { it.hasClass("results_details1") || it.tagName() == "li" } ?: return@mapNotNull null
                val title = row.selectFirst(".results_del_R_bookname, .bookName, .book_name, h3, h2")?.text()
                    ?: link.attr("title").ifBlank { link.text() }
                if (title.isBlank() || title in listOf("点击阅读", "查看详情")) return@mapNotNull null
                NovelBook(identifier, title, row.selectFirst(".results_del_R_writername, .authorName, .author, .bookAuthor")?.text().orEmpty(),
                    image(row.selectFirst("img")), source, listOf("轻小说"))
            }
        }.distinctBy { it.key }
        val books = parsedBooks.filterNot { ContentBlocklist.blocks(it.title) }
        val next = if (source == NovelSource.LINOVEL) {
            doc.select("a[href*=page=]").any { link ->
                Regex("[?&]page=(\\d+)").find(link.attr("href"))?.groupValues?.get(1)?.toIntOrNull() == page + 1
            }
        } else doc.select(".PageIn a[page], .informPageIn a[page]").any { it.attr("page").toIntOrNull() == page + 1 }
        return NovelPage(books, (page + 1).takeIf { next && parsedBooks.isNotEmpty() })
    }

    fun detail(original: NovelBook, html: String): NovelDetail {
        val doc = Jsoup.parse(html, original.source.bookUrl(original.id))
        val linovel = original.source == NovelSource.LINOVEL
        val title = doc.selectFirst(if (linovel) ".book-title" else ".bookContain_l_conh2 h2")?.text().orEmpty().ifBlank { original.title }
        val author = doc.selectFirst(if (linovel) ".breadcrumb-wrp a[href*=/user/info]" else ".bookContain_l_con .authorName")?.text()
            ?.removeSuffix("的作品").orEmpty().ifBlank { original.author }
        val intro = doc.selectFirst(if (linovel) ".about-text, .book-desc .text-content-actual, .book-desc, .book-intro" else "#li_booknote")?.wholeText()
            ?.trim().orEmpty().ifBlank { original.intro }
        val book = original.copy(title = title, author = author, intro = intro,
            cover = image(doc.selectFirst(if (linovel) ".meta-info .book-cover img" else ".bookContainImgBox img")).ifBlank { original.cover },
            tags = if (linovel) doc.select(".book-cats a[href*=/cat/]").map { it.text() }.ifEmpty { original.tags } else original.tags)
        val chapterAddress = Regex("https://www\\.linovel\\.net/book/${Regex.escape(original.id)}/\\d+\\.html")
        val volumes = if (linovel) doc.select(".book-index-tab .section-list > .section").mapNotNull { section ->
            val chapters = section.select(".chapter-list a[href]").mapNotNull { a ->
                val href = a.absUrl("href")
                if (!chapterAddress.matches(href)) null
                else NovelChapter(href, a.text(), restricted(a.parent() ?: a))
            }.distinctBy { it.url }
            chapters.takeIf { it.isNotEmpty() }?.let { NovelVolume(section.selectFirst(".volume-title")?.text().orEmpty().ifBlank { "章节目录" }, it) }
        } else {
            val result = ArrayList<NovelVolume>(); var volume = "章节目录"; val chapters = ArrayList<NovelChapter>()
            fun flush() { if (chapters.isNotEmpty()) { result.add(NovelVolume(volume, chapters.toList())); chapters.clear() } }
            doc.select("#chapter_con .mainListTop, #chapter_con li.chapterlist").forEach { row ->
                if (row.hasClass("mainListTop")) { flush(); volume = row.selectFirst(".mainListTl")?.text().orEmpty().ifBlank { "章节目录" } }
                else row.selectFirst("a[href]")?.let { a ->
                    val href = a.absUrl("href")
                    if (Regex("https://www\\.8kana\\.com/read/\\d+\\.html").matches(href)) {
                        chapters.add(NovelChapter(href, a.selectFirst(".ListName")?.text().orEmpty().ifBlank { a.text() }, restricted(row)))
                    }
                }
            }; flush(); result
        }
        if (volumes.isEmpty()) throw IOException("暂未读取到目录，请重试")
        return NovelDetail(book, volumes, doc.selectFirst(if (linovel) ".book-last-update" else ".bookContain_Title_In .right")?.text().orEmpty())
    }

    fun content(source: NovelSource, html: String, url: String): NovelContent {
        val doc = Jsoup.parse(html, url)
        val container = doc.selectFirst(if (source == NovelSource.LINOVEL) ".article-text" else ".myContent")
        if (container == null) {
            val gate = doc.selectFirst(".vipContent, .pay-content, .login-content, .subscribe, #readVip")?.text().orEmpty()
            return if (gate.isNotBlank() && listOf("登录", "付费", "购买", "VIP", "订阅").any { it in gate })
                NovelContent(emptyList(), gate.take(250)) else throw IOException("暂未读取到正文，请重试")
        }
        container.select("script, style, iframe, button, .advertisement, .adsbygoogle").remove()
        val blocks = ArrayList<NovelBlock>(); val text = StringBuilder()
        fun flush() { text.toString().replace('\u00a0', ' ').trim().takeIf { it.isNotEmpty() }?.let { blocks.add(NovelBlock.Text(it)) }; text.setLength(0) }
        fun walk(node: Node) {
            when (node) {
                is TextNode -> text.append(node.wholeText)
                is Element -> when (node.normalName()) {
                    "img" -> { flush(); image(node).takeIf { it.isNotBlank() }?.let { blocks.add(NovelBlock.Image(it)) } }
                    "br" -> flush()
                    "p", "div" -> { flush(); node.childNodes().forEach(::walk); flush() }
                    else -> node.childNodes().forEach(::walk)
                }
            }
        }
        container.childNodes().forEach(::walk); flush()
        if (blocks.isEmpty()) throw IOException("章节内容为空，请重试")
        return NovelContent(blocks)
    }
}

class NovelRepository(context: android.content.Context? = null, private val requestClient: OkHttpClient? = null) {
    private val disk = context?.let(::NovelDetailCache)
    companion object {
        private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .eventListenerFactory { call -> call.request().tag(NovelNetworkTiming::class.java) ?: EventListener.NONE }.build()
        private val chapterClient by lazy { client.newBuilder().readTimeout(10, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build() }
        private val details = android.util.LruCache<String, CachedNovelDetail>(8)
        private val detailLocks = Array(16) { Mutex() }
        private val chapters = android.util.LruCache<String, NovelContent>(4)
        private val searchLock = Mutex()
        private var lastSearchFinished = 0L
        private var searchResumeAt = 0L
    }
    suspend fun list(source: NovelSource, recent: Boolean = false, page: Int = 1, keyword: String = "", category: String = source.categories.first().id): NovelPage = withContext(Dispatchers.IO) {
        if (!source.enabled) throw IOException("该来源已移除")
        val kind = source.categories.firstOrNull { it.id == category } ?: source.categories.first()
        val url = if (source == NovelSource.LINOVEL) {
            if (keyword.isBlank()) "${source.base}/cat/${kind.id}.html?sort=${if (recent) "updates" else "hot"}&page=$page"
            else "${source.base}/search/?kw=${java.net.URLEncoder.encode(keyword, "UTF-8")}&page=$page"
        } else if (keyword.isNotBlank()) "${source.base}/www/search?keyword=${java.net.URLEncoder.encode(keyword, "UTF-8")}&type=1&page=$page"
        else "${source.base}/www/index/stack/1-0-0-0-${kind.id.replace(':', '-')}-0-0-0-${if (recent) 0 else 1}-0?page=$page.html"
        val request = Request.Builder().url(url).header("Referer", source.base + "/")
        val started = android.os.SystemClock.elapsedRealtime()
        val timing = if (BuildConfig.DEBUG) NovelNetworkTiming() else null
        if (timing != null) {
            request.tag(NovelNetworkTiming::class.java, timing)
            Log.w("ACGTVNovel", "catalog_start source=$source category=${kind.id} page=$page")
        }
        val html = if (source == NovelSource.LINOVEL && keyword.isNotBlank()) searchLock.withLock {
            // Search responses are rate limited, including requests for consecutive pages.
            val remaining = searchResumeAt - SystemClock.elapsedRealtime()
            if (remaining > 0) throw SearchRateLimitException(remaining)
            delay((1200L - (SystemClock.elapsedRealtime() - lastSearchFinished)).coerceAtLeast(0))
            try { fetch(request.build()).also(NovelParser::checkResponse) }
            catch (e: SearchRateLimitException) {
                searchResumeAt = SystemClock.elapsedRealtime() + e.waitMillis
                throw e
            } finally { lastSearchFinished = SystemClock.elapsedRealtime() }
        } else fetch(request.build())
        val fetched = SystemClock.elapsedRealtime(); val parseCpu = SystemClock.currentThreadTimeMillis()
        val pageResult = NovelParser.list(source, html, url, page, kind.id)
        if (BuildConfig.DEBUG) Log.w("ACGTVNovel", "catalog source=$source category=${kind.id} page=$page books=${pageResult.books.size} chars=${html.length} network_ms=${fetched-started} parse_ms=${SystemClock.elapsedRealtime()-fetched} parse_cpu_ms=${SystemClock.currentThreadTimeMillis()-parseCpu} elapsed_ms=${SystemClock.elapsedRealtime()-started} ${timing?.summary()}")
        pageResult
    }
    suspend fun detail(book: NovelBook): NovelDetail = detailUpdates(book).first()
    internal fun detailUpdates(book: NovelBook) = flow {
        if (!book.source.enabled) throw IOException("该来源已移除")
        ContentBlocklist.requireAllowed(book.title)
        val cached = details.get(book.key) ?: disk?.read(book)?.also { details.put(book.key, it) }
        if (cached != null) {
            ContentBlocklist.requireAllowed(cached.detail.book.title)
            if (BuildConfig.DEBUG) Log.w("ACGTVNovel", "detail_cache book=${book.id} fresh=${cached.fresh(System.currentTimeMillis())} chapters=${cached.detail.chapters.size}")
            emit(cached.detail)
            if (cached.fresh(System.currentTimeMillis())) return@flow
        }
        val lock = detailLocks[(book.key.hashCode() and Int.MAX_VALUE) % detailLocks.size]
        val updated = try { lock.withLock {
            val shared = details.get(book.key)
            if (shared != null && shared !== cached && shared.fresh(System.currentTimeMillis())) shared.detail
            else {
                val started = SystemClock.elapsedRealtime()
                val timing = if (BuildConfig.DEBUG) NovelNetworkTiming() else null
                val request = Request.Builder().url(book.source.bookUrl(book.id))
                if (timing != null) request.tag(NovelNetworkTiming::class.java, timing)
                val html = fetch(request.build()); val fetched = SystemClock.elapsedRealtime()
                val cpu = SystemClock.currentThreadTimeMillis()
                val value = NovelParser.detail(book, html)
                ContentBlocklist.requireAllowed(value.book.title)
                if (BuildConfig.DEBUG) Log.w("ACGTVNovel", "detail_loaded book=${book.id} chapters=${value.chapters.size} network_ms=${fetched-started} parse_ms=${SystemClock.elapsedRealtime()-fetched} parse_cpu_ms=${SystemClock.currentThreadTimeMillis()-cpu} ${timing?.summary()}")
                val snapshot = CachedNovelDetail(value, System.currentTimeMillis())
                details.put(book.key, snapshot)
                try { disk?.write(snapshot) } catch (failure: Exception) { Log.w("ACGTVNovel", "Unable to cache directory", failure) }
                value
            }
        } } catch (failure: CancellationException) { throw failure }
        catch (failure: ContentBlockedException) { throw failure }
        catch (failure: Exception) {
            if (cached == null) throw failure
            Log.w("ACGTVNovel", "Directory refresh failed; retained cached directory", failure)
            return@flow
        }
        if (updated != cached?.detail) emit(updated)
    }.flowOn(Dispatchers.IO)
    suspend fun content(book: NovelBook, chapter: NovelChapter): NovelContent {
        ContentBlocklist.requireAllowed(book.title)
        if (!book.source.enabled) throw IOException("该来源已移除")
        return chapters.get(chapter.url) ?: withContext(Dispatchers.IO) {
            if (chapter.restricted) return@withContext NovelContent(emptyList(), "本章节需要登录或付费，请前往原站查看权限")
            if (!chapter.url.startsWith(book.source.base + "/")) throw IOException("无效的章节地址")
            if (BuildConfig.DEBUG) Log.w("ACGTVNovel", "chapter_request source=${book.source} token=${chapter.url.hashCode()}")
            NovelParser.content(book.source, fetch(Request.Builder().url(chapter.url).header("Referer", book.source.bookUrl(book.id))
                .tag(ChapterRequest::class.java, ChapterRequest(chapter.url.hashCode(), SystemClock.elapsedRealtime())).build()), chapter.url)
                .also { if (it.restriction == null) chapters.put(chapter.url, it) }
        }
    }
    private suspend fun fetch(request: Request): String = suspendCancellableCoroutine { continuation ->
        val trace = request.tag(ChapterRequest::class.java)
        val call = (requestClient ?: if (trace != null) chapterClient else client).newCall(request.newBuilder().header("User-Agent", "ACGTV/0.1").build()); continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (BuildConfig.DEBUG && trace != null) Log.w("ACGTVNovel", "chapter_network_failed token=${trace.token} elapsed_ms=${SystemClock.elapsedRealtime()-trace.started} cancelled=${call.isCanceled()} type=${e.javaClass.simpleName}")
                if (BuildConfig.DEBUG && request.tag(NovelNetworkTiming::class.java) != null) Log.w("ACGTVNovel", "catalog_network_failed error=${e.javaClass.simpleName} ${request.tag(NovelNetworkTiming::class.java)?.summary()}")
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                if (BuildConfig.DEBUG && trace != null) Log.w("ACGTVNovel", "chapter_response token=${trace.token} http=${response.code} headers_ms=${SystemClock.elapsedRealtime()-trace.started}")
                try {
                    val text = response.use {
                        if (it.code == 429) throw SearchRateLimitException(SearchRetryPolicy.delayMillis(it.header("Retry-After"), System.currentTimeMillis()))
                        if (!it.isSuccessful) throw IOException("来源暂时不可用（${it.code}），请重试")
                        val body = it.body ?: throw IOException("来源未返回内容")
                        body.charStream().use { reader ->
                            val result = StringBuilder(); val buffer = CharArray(8192)
                            while (true) { val size = reader.read(buffer); if (size < 0) break; result.append(buffer, 0, size); if (result.length > 8_000_000) throw IOException("页面内容过大，请稍后重试") }
                            result.toString()
                        }
                    }
                    if (BuildConfig.DEBUG && trace != null) Log.w("ACGTVNovel", "chapter_body token=${trace.token} elapsed_ms=${SystemClock.elapsedRealtime()-trace.started} chars=${text.length}")
                    if (continuation.isActive) continuation.resume(text)
                } catch (e: Exception) {
                    if (BuildConfig.DEBUG && trace != null) Log.w("ACGTVNovel", "chapter_body_failed token=${trace.token} http=${response.code} elapsed_ms=${SystemClock.elapsedRealtime()-trace.started} type=${e.javaClass.simpleName}")
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }
}

private data class ChapterRequest(val token: Int, val started: Long)

private class NovelNetworkTiming : EventListener() {
    private val start = SystemClock.elapsedRealtime()
    private var dnsStart = 0L; private var dnsMs = 0L
    private var connectStart = 0L; private var connectMs = 0L
    private var tlsStart = 0L; private var tlsMs = 0L
    private var headersMs = 0L; private var connects = 0; private var reused = false
    override fun dnsStart(call: Call, domainName: String) { dnsStart = SystemClock.elapsedRealtime() }
    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) { dnsMs += SystemClock.elapsedRealtime() - dnsStart }
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) { connects++; connectStart = SystemClock.elapsedRealtime() }
    override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) { connectMs += SystemClock.elapsedRealtime() - connectStart }
    override fun secureConnectStart(call: Call) { tlsStart = SystemClock.elapsedRealtime() }
    override fun secureConnectEnd(call: Call, handshake: Handshake?) { tlsMs += SystemClock.elapsedRealtime() - tlsStart }
    override fun connectionAcquired(call: Call, connection: Connection) { reused = connects == 0 }
    override fun responseHeadersEnd(call: Call, response: Response) { headersMs = SystemClock.elapsedRealtime() - start }
    fun summary() = "dns_ms=$dnsMs connect_ms=$connectMs tls_ms=$tlsMs headers_ms=$headersMs connects=$connects reused=$reused"
}
