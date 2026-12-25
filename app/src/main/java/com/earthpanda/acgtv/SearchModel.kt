package com.earthpanda.acgtv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

internal enum class SearchMedia { COMIC, NOVEL }
internal enum class SearchSource(val label: String, val media: SearchMedia) {
    DOGE("漫画狗", SearchMedia.COMIC), KUAIKAN("快看漫画", SearchMedia.COMIC),
    LINOVEL("轻之文库", SearchMedia.NOVEL), KANA("不可能的世界", SearchMedia.NOVEL);
    companion object { fun forMedia(media: SearchMedia) = entries.filter { it.media == media } }
}
internal data class SearchEntry(val comic: Comic? = null, val novel: NovelBook? = null) {
    val key get() = comic?.let { "${it.source}:${it.id}" } ?: novel!!.key
    val title get() = comic?.title ?: novel!!.title
    fun poster(): PosterItem<SearchEntry> = novel?.let {
        PosterItem(this, it.id, it.title, it.cover, it.author, it.source.name, it.source.bookUrl(it.id), true)
    } ?: comic!!.let { PosterItem(this, it.id, it.title, it.cover, it.authors, it.source.name, if (it.source == Source.DOGE) "https://dogemanga.com/" else "") }
}
internal data class SearchPage(val items: List<SearchEntry>, val next: String?)
internal data class SearchBatch(val items: List<SearchEntry> = emptyList(),
    val next: String? = null, val started: Boolean = false, val visited: Set<String> = emptySet()) {
    val hasMore get() = !started || next != null
}

/** Append an upstream page intact, retaining only that source's cursor and visited history. */
internal suspend fun nextSearchBatch(previous: SearchBatch, fetch: suspend (String?) -> SearchPage): SearchBatch {
    val known = previous.items.mapTo(mutableSetOf()) { it.key }
    var cursor = previous.next
    var started = previous.started
    val visited = previous.visited.toMutableSet()
    var requests = 0
    val added = mutableListOf<SearchEntry>()
    while ((!started || cursor != null) && requests < 5) {
        val token = cursor ?: "<first>"
        if (!visited.add(token)) { cursor = null; break }
        val page = fetch(cursor)
        requests++; started = true
        val unique = page.items.filter { known.add(it.key) }
        added.addAll(unique.filterNot { ContentBlocklist.blocks(it.title) })
        cursor = page.next?.takeUnless { it in visited || unique.isEmpty() && page.items.isNotEmpty() }
        if (added.isNotEmpty()) break
    }
    return SearchBatch(previous.items + added, cursor, started, visited)
}
internal data class SearchResult(val batch: SearchBatch = SearchBatch(), val loading: Boolean = false,
    val ready: Boolean = false, val error: String? = null, val retrySeconds: Long = 0)
internal data class SearchState(val keyword: String = "", val media: SearchMedia = SearchMedia.COMIC,
    val source: SearchSource = SearchSource.DOGE, val results: Map<SearchSource, SearchResult> = emptyMap()) {
    val result get() = results[source] ?: SearchResult()
}

internal class SearchModel : ViewModel() {
    private val comics = ComicRepository()
    private val novels = NovelRepository()
    private val mutable = MutableStateFlow(SearchState())
    val state = mutable.asStateFlow()
    private val jobs = mutableMapOf<SearchSource, Job>()
    private val saved = LinkedHashMap<Pair<String, SearchSource>, SearchResult>()
    private var generation = 0
    private var manuallySelected = false

    fun search(text: String, media: SearchMedia = mutable.value.media) {
        val term = text.trim()
        if (term == mutable.value.keyword && media == mutable.value.media && mutable.value.results.isNotEmpty()) return
        jobs.values.forEach { it.cancel() }; jobs.clear(); generation++; manuallySelected = false
        val sources = SearchSource.forMedia(media)
        val results = if (term.isEmpty()) emptyMap() else sources.associateWith { saved[term to it] ?: SearchResult() }
        mutable.value = SearchState(term, media, sources.first(), results)
        if (term.isNotEmpty()) sources.forEach { if (results[it]?.ready != true) load(it) }
    }
    fun select(source: SearchSource) {
        if (source.media != mutable.value.media) return
        manuallySelected = true
        mutable.value = mutable.value.copy(source = source)
    }
    fun more(retry: Boolean = false) = load(mutable.value.source, retry)
    private fun load(source: SearchSource, retry: Boolean = false) {
        val state = mutable.value; val old = state.results[source] ?: return
        if (state.keyword.isBlank() || old.loading || jobs[source]?.isActive == true || !old.batch.hasMore || old.error != null && !retry) return
        val version = generation; val term = state.keyword
        update(source, old.copy(loading = true, error = null))
        jobs[source] = viewModelScope.launch {
            try {
                val batch = nextSearchBatch(old.batch) { cursor ->
                    if (BuildConfig.DEBUG) android.util.Log.d("ACGTVSearch", "page_request source=$source query_id=$version cursor=${cursor ?: "first"}")
                    if (source.media == SearchMedia.COMIC) {
                        val page = comics.search(term, if (source == SearchSource.DOGE) Source.DOGE else Source.KUAIKAN, cursor)
                        SearchPage(page.comics.map { SearchEntry(comic = it) }, page.next)
                    } else {
                        val page = novels.list(if (source == SearchSource.LINOVEL) NovelSource.LINOVEL else NovelSource.KANA, page = cursor?.toIntOrNull() ?: 1, keyword = term)
                        SearchPage(page.books.map { SearchEntry(novel = it) }, page.next?.toString())
                    }
                }
                if (version == generation) {
                    val result = SearchResult(batch, ready = true)
                    if (BuildConfig.DEBUG) android.util.Log.d("ACGTVSearch", "page_ready source=$source query_id=$version items=${batch.items.size} has_more=${batch.hasMore}")
                    saved[term to source] = result
                    while (saved.size > 8) saved.remove(saved.keys.first())
                    update(source, result)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val failed = old.copy(error = e.message ?: "搜索失败，请重试")
                val until = android.os.SystemClock.elapsedRealtime() + ((e as? SearchRateLimitException)?.waitMillis ?: 0)
                while (version == generation) {
                    val remaining = until - android.os.SystemClock.elapsedRealtime()
                    update(source, failed.copy(retrySeconds = ((remaining + 999) / 1000).coerceAtLeast(0)))
                    if (remaining <= 0) break
                    delay(remaining.coerceAtMost(1000))
                }
            }
        }
    }
    private fun update(source: SearchSource, result: SearchResult) {
        val value = mutable.value
        val results = value.results + (source to result)
        val preferred = SearchSource.forMedia(value.media).first()
        val selected = if (manuallySelected) value.source else when {
            results[preferred]?.batch?.items?.isNotEmpty() == true -> preferred
            results[value.source]?.batch?.items?.isNotEmpty() == true -> value.source
            else -> SearchSource.forMedia(value.media).firstOrNull { results[it]?.batch?.items?.isNotEmpty() == true } ?: value.source
        }
        mutable.value = value.copy(source = selected, results = results)
    }
}
