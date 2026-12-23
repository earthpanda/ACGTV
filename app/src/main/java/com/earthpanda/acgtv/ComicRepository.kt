package com.earthpanda.acgtv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class Source(val label: String) { KOMIIC("Komiic"), DOGE("漫画狗") }
data class Comic(val id: String, val title: String, val cover: String, val authors: String, val source: Source = Source.KOMIIC)
data class Chapter(val id: String, val title: String)
data class Page(val url: String, val referer: String)
data class ComicDetail(val comic: Comic, val chapters: List<Chapter>)
data class ComicPage(val comics: List<Comic>, val next: String?)

class ComicRepository {
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS).build()
    private val fields = "id title imageUrl authors { name }"

    suspend fun list(recent: Boolean, source: Source, next: String? = null): ComicPage {
        if (source == Source.DOGE) return dogeList(next ?: if (recent) "?s=1" else "")
        val operation = if (recent) "recentUpdate" else "hotComics"
        val pagination = JSONObject().put("offset", 0).put("limit", 30)
            .put("orderBy", if (recent) "DATE_UPDATED" else "MONTH_VIEWS")
            .put("status", "").put("asc", false)
        val data = query("query(\$p: Pagination!) { comics: $operation(pagination: \$p) { $fields } }", JSONObject().put("p", pagination))
        return ComicPage(comics(data.getJSONArray("comics")), null)
    }

    suspend fun search(keyword: String, source: Source, next: String? = null): ComicPage {
        if (source == Source.DOGE) return dogeList(next ?: ("?q=" + URLEncoder.encode(keyword, "UTF-8")))
        val data = query("query(\$keyword: String!) { searchComicsAndAuthors(keyword: \$keyword) { comics { $fields } } }", JSONObject().put("keyword", keyword))
        return ComicPage(comics(data.getJSONObject("searchComicsAndAuthors").getJSONArray("comics")), null)
    }

    suspend fun detail(work: Comic): ComicDetail {
        requireAllowed(work)
        if (work.source == Source.DOGE) return dogeDetail(work).also { requireAllowed(it.comic) }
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
        return ComicDetail(comic, chapters)
    }

    suspend fun pages(work: Comic, chapter: Chapter): List<Page> {
        requireAllowed(work)
        if (work.source == Source.DOGE) {
            val document = Jsoup.parse(get(chapter.id), chapter.id)
            return document.select("img.site-reader__image[data-page-image-url]").map {
                Page(it.absUrl("data-page-image-url"), chapter.id)
            }.filter { it.url.startsWith("https://") }
        }
        val data = query("query(\$id: ID!) { imagesByChapterId(chapterId: \$id) { kid } }", JSONObject().put("id", chapter.id))
        val array = data.getJSONArray("imagesByChapterId")
        return (0 until array.length()).map { Page("https://komiic.com/api/image/" + array.getJSONObject(it).getString("kid"), "https://komiic.com/comic/${work.id}/chapter/${chapter.id}/page/${it + 1}") }
    }

    private fun requireAllowed(work: Comic) {
        if (ContentBlocklist.blocks(work.title)) throw IOException("该作品不可显示")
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
        return ComicPage(comics, next)
    }

    private suspend fun dogeDetail(work: Comic): ComicDetail {
        val url = "https://dogemanga.com/m/${work.id}?l=en"
        val doc = Jsoup.parse(get(url), url)
        val authors = doc.select("h4 a").map { it.text() }.filter { it.isNotBlank() }.joinToString(" / ")
        val chapters = doc.select("#site-manga__tab-pane-all a.site-manga-thumbnail__link[href]").mapNotNull {
            val chapterUrl = it.absUrl("href")
            if (!chapterUrl.startsWith("https://dogemanga.com/")) null else Chapter(chapterUrl, it.text().ifBlank { "章节" })
        }
        return ComicDetail(work.copy(authors = authors), chapters)
    }

    private suspend fun get(url: String, ajax: Boolean = false): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).header("User-Agent", "ACGTV/0.1 (https://github.com/earthpanda/ACGTV)")
        if (ajax) builder.header("X-Requested-With", "XMLHttpRequest")
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("服务返回 HTTP ${response.code}")
            response.body?.string() ?: throw IOException("服务返回空内容")
        }
    }

    private suspend fun query(query: String, variables: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject().put("query", query).put("variables", variables).toString()
        val request = Request.Builder().url("https://komiic.com/api/query")
            .header("User-Agent", "ACGTV/0.1 (https://github.com/earthpanda/ACGTV)")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("服务返回 HTTP ${response.code}")
            val result = JSONObject(response.body?.string() ?: throw IOException("服务返回空内容"))
            if (result.optJSONArray("errors")?.length()?.let { it > 0 } == true) throw IOException("服务暂时不可用")
            result.optJSONObject("data") ?: throw IOException("服务未返回数据")
        }
    }

    private fun comics(array: JSONArray): List<Comic> = (0 until array.length()).map { comic(array.getJSONObject(it)) }
    private fun comic(value: JSONObject): Comic {
        val authors = value.optJSONArray("authors") ?: JSONArray()
        return Comic(value.getString("id"), value.optString("title", "未命名"), value.optString("imageUrl", ""),
            (0 until authors.length()).map { authors.getJSONObject(it).optString("name") }.filter { it.isNotBlank() }.joinToString(" / "))
    }
}
