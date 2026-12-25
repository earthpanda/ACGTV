package com.earthpanda.acgtv

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class NovelQuery(val source: NovelSource = NovelSource.LINOVEL, val recent: Boolean = false, val keyword: String = "", val shelf: Boolean = false, val category: String = source.categories.first().id)
internal data class NovelCatalog(val query: NovelQuery, val books: List<NovelBook> = emptyList(), val next: Int? = null,
    val ready: Boolean = false, val loading: Boolean = false, val error: String? = null)

internal object NovelCatalogCachePolicy {
    const val MAX_AGE_MS = 5 * 60 * 1000L
    fun isFresh(savedAt: Long, now: Long) = now - savedAt in 0 until MAX_AGE_MS
}

internal class NovelLibraryModel(application: Application) : AndroidViewModel(application) {
    private val repository = NovelRepository()
    private val database = ReadingDatabase.get(application)
    private val cache = LinkedHashMap<NovelQuery, NovelCatalog>()
    private val mutable = MutableStateFlow(NovelCatalog(NovelQuery()))
    val state = mutable.asStateFlow()
    private var task: Job? = null
    private var generation = 0
    private var retryFirstPage = false
    private fun cacheable(query: NovelQuery) = !query.shelf && query.keyword.isBlank()

    fun shelf(query: NovelQuery, books: List<NovelBook>) {
        task?.cancel(); generation++
        retryFirstPage = false
        mutable.value = NovelCatalog(query.copy(shelf = true), books, ready = true)
    }

    fun select(query: NovelQuery, retry: Boolean = false) {
        if (!retry && mutable.value.query == query && (mutable.value.loading || mutable.value.ready)) return
        task?.cancel(); generation++
        retryFirstPage = false
        cache[query]?.takeIf { it.ready && !retry }?.let { mutable.value = it.copy(loading = false); return }
        val fallback = mutable.value.takeIf { it.query == query && it.ready }
        mutable.value = fallback?.copy(loading = true, error = null) ?: NovelCatalog(query, loading = true)
        val version = generation
        task = viewModelScope.launch {
            val cacheStart = android.os.SystemClock.elapsedRealtime()
            val saved = if (cacheable(query)) try { database.novelCatalog(query.source, query.category, query.recent) }
                catch (e: CancellationException) { throw e } catch (_: Exception) { null } else null
            if (version != generation) return@launch
            if (saved != null) {
                val fresh = !retry && NovelCatalogCachePolicy.isFresh(saved.savedAt, System.currentTimeMillis())
                val value = NovelCatalog(query, saved.page.books, saved.page.next, ready = true, loading = !fresh)
                mutable.value = value
                if (BuildConfig.DEBUG) android.util.Log.w("ACGTVNovel", "catalog_cache source=${query.source} category=${query.category} books=${value.books.size} age_ms=${System.currentTimeMillis()-saved.savedAt} fresh=$fresh read_ms=${android.os.SystemClock.elapsedRealtime()-cacheStart}")
                if (fresh) { remember(value); return@launch }
            }
            loadPage(query, 1, emptyList(), version)
        }
    }
    fun more(retry: Boolean = false) {
        val current = mutable.value
        if (!current.ready || current.loading || current.next == null || (current.error != null && !retry)) return
        mutable.value = current.copy(loading = true, error = null)
        fetch(current.next, current.books)
    }
    fun retry() { if (mutable.value.ready && !retryFirstPage) more(true) else select(mutable.value.query, true) }
    private fun remember(value: NovelCatalog) {
        cache[value.query] = value; while (cache.size > 6) cache.remove(cache.keys.first())
    }
    private fun fetch(page: Int, previous: List<NovelBook>) {
        val version = generation; val query = mutable.value.query
        task = viewModelScope.launch { loadPage(query, page, previous, version) }
    }
    private suspend fun loadPage(query: NovelQuery, page: Int, previous: List<NovelBook>, version: Int) {
        try {
            val result = repository.list(query.source, query.recent, page, query.keyword, query.category)
            if (version != generation) return
            val books = (previous + result.books).distinctBy { it.key }
            val next = result.next?.takeIf { it > page && (page == 1 || books.size > previous.size || result.books.isEmpty()) }
            val value = NovelCatalog(query, books, next, ready = true)
            retryFirstPage = false; remember(value)
            if (page == 1 && cacheable(query)) database.saveNovelCatalog(query.source, query.category, query.recent, result)
            mutable.value = value
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (version == generation) { retryFirstPage = page == 1; mutable.value = mutable.value.copy(loading = false, error = e.message ?: "加载失败，请重试") } }
    }
}
