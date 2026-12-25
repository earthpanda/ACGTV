package com.earthpanda.acgtv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.SystemClock
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.jsoup.parser.StreamParser
import java.net.URLEncoder
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class Source(val label: String) { KOMIIC("Komiic"), DOGE("漫画狗"), KUAIKAN("快看漫画") }
data class Comic(val id: String, val title: String, val cover: String, val authors: String, val source: Source = Source.KOMIIC)
data class Chapter(val id: String, val title: String, val restricted: Boolean = false)
data class Page(val url: String, val referer: String)
data class ComicDetail(val comic: Comic, val chapters: List<Chapter>)
data class ComicPage(val comics: List<Comic>, val next: String?)

internal fun resolveChapterUrl(href: String, base: HttpUrl): String? {
    val value = when {
        href.startsWith("https://dogemanga.com/") -> href
        href.startsWith("/") && !href.startsWith("//") -> "https://dogemanga.com$href"
        else -> base.resolve(href)?.toString().orEmpty()
    }
    return value.takeIf { it.startsWith("https://dogemanga.com/") }
}

internal data class ParsedComicDetail(val authors: String, val chapters: List<Chapter>, val fastPath: Boolean = false)

private val directoryStart = Regex("""(?is)\bid\s*=\s*["']site-manga__tab-pane-all["']""")
private val directoryEnd = Regex("""(?is)\bid\s*=\s*["']site-manga__tab-pane-(?!all["'])[^"']+["']""")
private val hrefAttribute = Regex("""(?is)\bhref\s*=\s*["']([^"']*)["']""")
private val valueAttribute = Regex("""(?is)\bvalue\s*=\s*["']([^"']*)["']""")
private val visibleChapterTitle = Regex("""(?is)<span\s+class\s*=\s*["']text-center["']\s*>([^<]*)<span\s*/\s*>""")
private val titleWhitespace = Regex("\\s+")
private const val PANE_ALL = "id=\"site-manga__tab-pane-all\""
private const val PANE_OTHER = "id=\"site-manga__tab-pane-"
private const val TITLE_OPEN = "<span class=\"text-center\">"
private const val TITLE_CLOSE = "<span/>"

private fun fastComicDetail(body: String, url: String): ParsedComicDetail? {
    val profileStart = if (BuildConfig.DEBUG) System.nanoTime() else 0L
    val normalStart = body.indexOf(PANE_ALL)
    val start = if (normalStart >= 0) normalStart else directoryStart.find(body)?.range?.first ?: return null
    val afterStart = if (normalStart >= 0) start + PANE_ALL.length else directoryStart.find(body, start)?.range?.last?.plus(1) ?: return null
    val normalEnd = body.indexOf(PANE_OTHER, afterStart)
    val end = if (normalEnd >= 0) normalEnd else directoryEnd.find(body, afterStart)?.range?.first ?: return null
    val selectorStart = body.indexOf("<select class=\"site-selector\" data-kind=\"publication\"")
    if (selectorStart < 0 || selectorStart >= start) return null
    val selectorClose = body.indexOf("</select>", selectorStart)
    if (selectorClose < 0 || selectorClose >= start) return null
    val header = Jsoup.parse(body.substring(0, selectorStart) + body.substring(selectorClose + 9, start), url)
    val headerDone = if (BuildConfig.DEBUG) System.nanoTime() else 0L
    val options = ArrayList<Pair<String, String>>()
    var optionCursor = selectorStart
    while (true) {
        val optionStart = body.indexOf("<option", optionCursor)
        if (optionStart < 0 || optionStart >= selectorClose) break
        val optionTagEnd = body.indexOf('>', optionStart)
        val optionEnd = body.indexOf("</option>", optionTagEnd + 1)
        if (optionTagEnd < 0 || optionEnd < 0 || optionEnd >= selectorClose) return null
        val optionTag = body.substring(optionStart, optionTagEnd + 1)
        val value = valueAttribute.find(optionTag)?.groupValues?.get(1)
        if (value != null) {
            val rawTitle = body.substring(optionTagEnd + 1, optionEnd)
            if ('<' in rawTitle) return null
            val decoded = if ('&' in rawTitle) Parser.unescapeEntities(rawTitle, false) else rawTitle
            val optionTitle = decoded.trim().replace(titleWhitespace, " ")
            val optionValue = if ('&' in value) Parser.unescapeEntities(value, true) else value
            options.add(optionValue to optionTitle)
        } else if (optionTag.contains("value", ignoreCase = true)) return null
        optionCursor = optionEnd + 9
    }
    val optionsDone = if (BuildConfig.DEBUG) System.nanoTime() else 0L
    if (options.isEmpty()) return null
    val base = url.toHttpUrl()
    val chapters = ArrayList<Chapter>(options.size)
    var cursor = afterStart
    for (option in options) {
        val token = body.indexOf("site-manga-thumbnail__link", cursor)
        if (token < 0 || token >= end) return null
        val lowerTagStart = body.lastIndexOf("<a", token)
        val tagStart = if (lowerTagStart >= cursor && body.indexOf('>', lowerTagStart) >= token) lowerTagStart
            else body.lastIndexOf("<a", token, ignoreCase = true)
        val tagEnd = body.indexOf('>', token)
        if (tagStart < cursor || tagEnd < 0 || tagEnd >= end || body.indexOf('>', tagStart) != tagEnd) return null
        val href = hrefAttribute.find(body.substring(tagStart, tagEnd + 1))?.groupValues?.get(1) ?: return null
        val lowerClose = body.indexOf("</a", tagEnd + 1)
        val close = if (lowerClose >= 0 && lowerClose < end) lowerClose else body.indexOf("</a", tagEnd + 1, ignoreCase = true)
        if (close < 0 || close >= end) return null
        val titleStart = body.indexOf(TITLE_OPEN, tagEnd + 1)
        val valueStart = titleStart + TITLE_OPEN.length
        val titleEnd = if (titleStart >= 0 && titleStart < close) body.indexOf(TITLE_CLOSE, valueStart) else -1
        val title = if (titleEnd in valueStart until close && body.indexOf('<', valueStart) == titleEnd)
            body.substring(valueStart, titleEnd)
        else visibleChapterTitle.find(body.substring(tagEnd + 1, close))?.groupValues?.get(1) ?: return null
        val decodedHref = if ('&' in href) Parser.unescapeEntities(href, true) else href
        val decodedTitle = if ('&' in title) Parser.unescapeEntities(title, false) else title
        val optionTitle = option.second
        val chapterUrl = resolveChapterUrl(option.first, base) ?: return null
        if (resolveChapterUrl(decodedHref, base) != chapterUrl) return null
        if (decodedTitle != optionTitle && decodedTitle.trim().replace(titleWhitespace, " ") != optionTitle) return null
        chapters.add(Chapter(chapterUrl, optionTitle.ifBlank { "章节" }))
        cursor = close + 3
    }
    val extra = body.indexOf("site-manga-thumbnail__link", cursor)
    if (extra in 0 until end) return null
    val authors = header.getElementsByTag("h4").flatMap { it.getElementsByTag("a") }
        .map { it.text() }.filter { it.isNotBlank() }.joinToString(" / ")
    if (BuildConfig.DEBUG) println("ACGTVPerf detail_fast header_ms=${(headerDone - profileStart) / 1_000_000} options_ms=${(optionsDone - headerDone) / 1_000_000} validate_ms=${(System.nanoTime() - optionsDone) / 1_000_000}")
    return ParsedComicDetail(authors, chapters, fastPath = true)
}

internal fun parseComicDetail(body: String, url: String): ParsedComicDetail {
    fastComicDetail(body, url)?.let { return it }
    val authors = ArrayList<String>()
    val chapters = ArrayList<Chapter>()
    val base = url.toHttpUrl()
    StreamParser(Parser.htmlParser()).parse(body, url).use { parser ->
        val iterator = parser.iterator()
        while (iterator.hasNext()) {
            val element = iterator.next()
            if (element.normalName() != "a") continue
            var insideDirectory = false
            var insideAuthor = false
            var parent = element.parent()
            while (parent != null) {
                if (parent.id() == "site-manga__tab-pane-all") insideDirectory = true
                if (parent.normalName() == "h4") insideAuthor = true
                parent = parent.parent()
            }
            if (insideAuthor) element.text().takeIf { it.isNotBlank() }?.let(authors::add)
            if (insideDirectory && element.hasClass("site-manga-thumbnail__link") && element.hasAttr("href")) {
                val chapterUrl = resolveChapterUrl(element.attr("href"), base)
                if (chapterUrl != null) chapters.add(Chapter(chapterUrl, element.text().ifBlank { "章节" }))
            }
            element.remove()
        }
    }
    return ParsedComicDetail(authors.joinToString(" / "), chapters)
}

class ComicRepository(private val requestClient: OkHttpClient? = null) {
    companion object {
        private val client by lazy {
            OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS).build()
        }
    }
    private val fields = "id title imageUrl authors { name }"

    suspend fun list(recent: Boolean, source: Source, next: String? = null): ComicPage = withContext(Dispatchers.IO) {
        if (source == Source.DOGE) return@withContext dogeList(next ?: if (recent) "?s=1" else "")
        if (source == Source.KUAIKAN) return@withContext kuaikanList(recent, null, next)
        val operation = if (recent) "recentUpdate" else "hotComics"
        val pagination = JSONObject().put("offset", 0).put("limit", 30)
            .put("orderBy", if (recent) "DATE_UPDATED" else "MONTH_VIEWS")
            .put("status", "").put("asc", false)
        val data = query("query(\$p: Pagination!) { comics: $operation(pagination: \$p) { $fields } }", JSONObject().put("p", pagination))
        ComicPage(comics(data.getJSONArray("comics")), null)
    }

    suspend fun search(keyword: String, source: Source, next: String? = null): ComicPage = withContext(Dispatchers.IO) {
        if (source == Source.DOGE) return@withContext dogeList(next ?: ("?q=" + URLEncoder.encode(keyword, "UTF-8")))
        if (source == Source.KUAIKAN) return@withContext kuaikanList(false, keyword, next)
        val data = query("query(\$keyword: String!) { searchComicsAndAuthors(keyword: \$keyword) { comics { $fields } } }", JSONObject().put("keyword", keyword))
        ComicPage(comics(data.getJSONObject("searchComicsAndAuthors").getJSONArray("comics")), null)
    }

    suspend fun detail(work: Comic): ComicDetail = withContext(Dispatchers.IO) {
        requireAllowed(work)
        if (work.source == Source.DOGE) return@withContext dogeDetail(work).also { requireAllowed(it.comic) }
        if (work.source == Source.KUAIKAN) {
            val id = work.id.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: throw IOException("作品标识无效")
            val body = get("https://www.kuaikanmanhua.com/web/topic/$id")
            return@withContext ComicDetail(work, CompactChapterData.chapters(body))
        }
        val id = work.id
        val data = query("query(\$id: ID!) { comicById(comicId: \$id) { $fields } chaptersByComicId(comicId: \$id) { id serial type } }", JSONObject().put("id", id))
        val comic = comic(data.getJSONObject("comicById"))
        requireAllowed(comic)
        val array = data.getJSONArray("chaptersByComicId")
        val chapters = (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            val serial = item.optString("serial").takeUnless { it.isBlank() || it == "null" } ?: "${i + 1}"
            val kind = when (item.optString("type")) { "VOLUME" -> "卷"; "CHAPTER" -> "话"; else -> "章节" }
            Chapter(item.getString("id"), "$kind $serial")
        }
        ComicDetail(comic, chapters)
    }

    suspend fun pages(work: Comic, chapter: Chapter): List<Page> = withContext(Dispatchers.IO) {
        requireAllowed(work)
        if (chapter.restricted) throw IOException("此章节需要登录或付费")
        if (work.source == Source.KUAIKAN) return@withContext kuaikanPages(chapter)
        if (work.source == Source.DOGE) {
            val started = SystemClock.elapsedRealtime()
            val body = get(chapter.id)
            val fetched = SystemClock.elapsedRealtime()
            val document = Jsoup.parse(body, chapter.id)
            val pages = document.select("img.site-reader__image[data-page-image-url]").map {
                Page(it.absUrl("data-page-image-url"), chapter.id)
            }.filter { it.url.startsWith("https://") }
            if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "chapter_pages request_ms=${fetched - started} parse_ms=${SystemClock.elapsedRealtime() - fetched} pages=${pages.size}")
            if (pages.isEmpty()) throw IOException("来源没有返回可阅读的图片")
            return@withContext pages
        }
        val data = query("query(\$id: ID!) { imagesByChapterId(chapterId: \$id) { kid } }", JSONObject().put("id", chapter.id))
        val array = data.getJSONArray("imagesByChapterId")
        (0 until array.length()).map { Page("https://komiic.com/api/image/" + array.getJSONObject(it).getString("kid"), "https://komiic.com/comic/${work.id}/chapter/${chapter.id}/page/${it + 1}") }
    }

    private fun requireAllowed(work: Comic) {
        ContentBlocklist.requireAllowed(work.title)
    }

    private suspend fun kuaikanList(recent: Boolean, keyword: String?, cursor: String?): ComicPage {
        val page = cursor?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val limit = if (keyword == null) 24 else 20
        val url = if (keyword == null) "https://m.kuaikanmanhua.com/search/mini/topic/multi_filter?page=$page&size=$limit&tag_id=0&update_status=0&pay_status=0&sort=${if (recent) 3 else 2}&fav_filter=0&gender=0"
            else "https://api.kkmh.com/v1/search/topic?q=${URLEncoder.encode(keyword, "UTF-8")}&since=${(page - 1) * limit}&size=$limit"
        val json = JSONObject(get(url))
        if (json.optInt("code") != 200) throw IOException("来源暂时无法提供列表")
        val data = if (keyword == null) json.optJSONObject("hits") else json.optJSONObject("data")
        val array = data?.optJSONArray(if (keyword == null) "topicMessageList" else "hit") ?: JSONArray()
        val comics = (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optString("id"); val title = item.optString("title")
            if (id.isBlank() || title.isBlank()) return@mapNotNull null
            val authors = item.optString("author_name").ifBlank { item.optJSONObject("user")?.optString("nickname").orEmpty() }
            Comic(id, title, item.optString("vertical_image_url"), authors, Source.KUAIKAN)
        }
        val total = if (keyword == null) json.optInt("total", -1) else data?.optInt("total", -1) ?: -1
        val next = if (array.length() > 0 && (total > page * limit || total < 0 && array.length() == limit)) (page + 1).toString() else null
        return ComicPage(comics.filterNot { ContentBlocklist.blocks(it.title) }, next)
    }

    private suspend fun kuaikanPages(chapter: Chapter): List<Page> {
        val id = chapter.id.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: throw IOException("章节标识无效")
        val url = "https://www.kuaikanmanhua.com/web/comic/$id"
        val body = get(url)
        val start = body.indexOf("comic_images:[{")
        val end = if (start >= 0) body.indexOf("],is_pay_comic", start) else -1
        if (start < 0 || end < 0) throw IOException("来源没有返回可阅读的图片")
        val pattern = Regex("""\burl:(\"(?:\\.|[^\"\\])*\")""")
        val pages = pattern.findAll(body.substring(start, end)).mapNotNull {
            CompactChapterData.decode(it.groupValues[1])?.takeIf { image -> image.startsWith("https://") }?.let { image -> Page(image, url) }
        }.toList()
        if (pages.isEmpty()) throw IOException("来源没有返回可阅读的图片")
        return pages
    }

    private suspend fun dogeList(query: String): ComicPage {
        val endpoint = "https://dogemanga.com/_search".toHttpUrl()
        val url = endpoint.resolve(query)?.takeIf {
            it.isHttps && it.host == endpoint.host && it.encodedPath == endpoint.encodedPath
        } ?: throw IOException("列表地址无效")
        val json = JSONObject(get(url.toString(), ajax = true))
        val cards = json.getJSONArray("manga_cards")
        val comics = (0 until cards.length()).mapNotNull { i ->
            val doc = Jsoup.parse(cards.getString(i), "https://dogemanga.com/")
            val card = doc.selectFirst("[data-manga-id]") ?: return@mapNotNull null
            val title = card.selectFirst(".site-card__manga-title")?.text().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            Comic(card.attr("data-manga-id"), title, card.selectFirst("img.card-img-top")?.absUrl("src").orEmpty(), "", Source.DOGE)
        }
        val next = json.optString("next").takeUnless { it.isBlank() || it == "null" }
            ?.let { endpoint.resolve(it) ?: it.toHttpUrlOrNull() }
            ?.takeIf { it.isHttps && it.host == endpoint.host && it.encodedPath == endpoint.encodedPath }
            ?.toString()
        return ComicPage(comics.filterNot { ContentBlocklist.blocks(it.title) }, next)
    }

    private suspend fun dogeDetail(work: Comic): ComicDetail {
        val url = "https://dogemanga.com/m/${work.id}?l=en"
        val start = SystemClock.elapsedRealtime()
        val body = get(url)
        val fetched = SystemClock.elapsedRealtime()
        val cpuStart = SystemClock.currentThreadTimeMillis()
        val parsed = parseComicDetail(body, url)
        if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "detail request_ms=${fetched - start} extract_ms=${SystemClock.elapsedRealtime() - fetched} extract_cpu_ms=${SystemClock.currentThreadTimeMillis() - cpuStart} thread_priority=${android.os.Process.getThreadPriority(android.os.Process.myTid())} chars=${body.length} chapters=${parsed.chapters.size} fast=${parsed.fastPath}")
        return ComicDetail(work.copy(authors = parsed.authors), parsed.chapters)
    }

    private suspend fun get(url: String, ajax: Boolean = false): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).header("User-Agent", "ACGTV/0.1 (https://github.com/earthpanda/ACGTV)")
        if (ajax) builder.header("X-Requested-With", "XMLHttpRequest")
        (requestClient ?: client).newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("服务返回 HTTP ${response.code}")
            response.body?.string() ?: throw IOException("服务返回空内容")
        }
    }

    private suspend fun query(query: String, variables: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject().put("query", query).put("variables", variables).toString()
        val request = Request.Builder().url("https://komiic.com/api/query")
            .header("User-Agent", "ACGTV/0.1 (https://github.com/earthpanda/ACGTV)")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        (requestClient ?: client).newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("服务返回 HTTP ${response.code}")
            val result = JSONObject(response.body?.string() ?: throw IOException("服务返回空内容"))
            if (result.optJSONArray("errors")?.length()?.let { it > 0 } == true) throw IOException("服务暂时不可用")
            result.optJSONObject("data") ?: throw IOException("服务未返回数据")
        }
    }

    private fun comics(array: JSONArray): List<Comic> = (0 until array.length()).map { comic(array.getJSONObject(it)) }
        .filterNot { ContentBlocklist.blocks(it.title) }
    private fun comic(value: JSONObject): Comic {
        val authors = value.optJSONArray("authors") ?: JSONArray()
        return Comic(value.getString("id"), value.optString("title", "未命名"), value.optString("imageUrl", ""),
            (0 until authors.length()).map { authors.getJSONObject(it).optString("name") }.filter { it.isNotBlank() }.joinToString(" / "))
    }
}
