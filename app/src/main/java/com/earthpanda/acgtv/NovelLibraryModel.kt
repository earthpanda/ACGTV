package com.earthpanda.acgtv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class NovelQuery(val source: NovelSource = NovelSource.LINOVEL, val recent: Boolean = false, val keyword: String = "", val shelf: Boolean = false, val category: String = source.categories.first().id)
internal data class NovelCatalog(val query: NovelQuery, val books: List<NovelBook> = emptyList(), val next: Int? = null,
    val ready: Boolean = false, val loading: Boolean = false, val error: String? = null)

internal class NovelLibraryModel : ViewModel() {
    private val repository = NovelRepository()
    private val cache = LinkedHashMap<NovelQuery, NovelCatalog>()
    private val mutable = MutableStateFlow(NovelCatalog(NovelQuery()))
    val state = mutable.asStateFlow()
    private var task: Job? = null
    private var generation = 0

    fun shelf(query: NovelQuery, books: List<NovelBook>) {
        task?.cancel(); generation++
        mutable.value = NovelCatalog(query.copy(shelf = true), books, ready = true)
    }

    fun select(query: NovelQuery, retry: Boolean = false) {
        if (!retry && mutable.value.query == query && (mutable.value.loading || mutable.value.ready)) return
        task?.cancel(); generation++
        cache[query]?.takeIf { it.ready && !retry }?.let { mutable.value = it.copy(loading = false); return }
        mutable.value = NovelCatalog(query, loading = true)
        fetch(1, emptyList())
    }
    fun more(retry: Boolean = false) {
        val current = mutable.value
        if (!current.ready || current.loading || current.next == null || (current.error != null && !retry)) return
        mutable.value = current.copy(loading = true, error = null)
        fetch(current.next, current.books)
    }
    fun retry() { if (mutable.value.ready) more(true) else select(mutable.value.query, true) }
    private fun fetch(page: Int, previous: List<NovelBook>) {
        val version = generation; val query = mutable.value.query
        task = viewModelScope.launch {
            try {
                val result = repository.list(query.source, query.recent, page, query.keyword, query.category)
                if (version != generation) return@launch
                val books = (previous + result.books).distinctBy { it.key }
                val next = result.next?.takeIf { it > page && (page == 1 || books.size > previous.size) }
                val value = NovelCatalog(query, books, next, ready = true)
                cache[query] = value; while (cache.size > 6) cache.remove(cache.keys.first())
                mutable.value = value
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (version == generation) mutable.value = mutable.value.copy(loading = false, error = e.message ?: "加载失败，请重试") }
        }
    }
}
