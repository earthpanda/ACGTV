package com.earthpanda.acgtv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MainSection(val label: String) {
    SEARCH("搜索"), COMICS("漫画"), NOVELS("轻小说"), MINE("我的"), SETTINGS("设置")
}

sealed interface Screen {
    data class Catalog(
        val title: String,
        val comics: List<Comic>,
        val source: Source,
        val recent: Boolean = false,
        val keyword: String? = null,
        val next: String? = null,
        val queryId: Long = 0,
        val ready: Boolean = false,
        val loadingMore: Boolean = false,
        val moreError: String? = null,
    ) : Screen
    data object SearchStart : Screen
    data class Placeholder(val section: MainSection) : Screen
    data class Detail(val detail: ComicDetail, val ready: Boolean = true) : Screen
    data class Reader(val detail: ComicDetail, val chapter: Chapter, val pages: List<Page>, val index: Int = 0, val ready: Boolean = true) : Screen
}

data class UiState(
    val section: MainSection = MainSection.COMICS,
    val screen: Screen? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

class MainViewModel(private val loadInitialCatalog: Boolean = true) : ViewModel() {
    private val repository = ComicRepository()
    private val mutable = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = mutable.asStateFlow()
    private var comicsCatalog: Screen.Catalog? = null
    private var searchCatalog: Screen.Catalog? = null
    private var returnCatalog: Screen.Catalog? = null
    private var detail: Screen.Detail? = null
    private var task: Job? = null
    private var pageTask: Job? = null
    private var retryAction: (() -> Unit)? = null
    private var sequence = 0L
    private val cursorHistory = mutableMapOf<Long, MutableSet<String>>()
    var selectedSource: Source = Source.DOGE
        private set

    init { if (loadInitialCatalog) loadCatalog(false) }

    fun selectSection(section: MainSection) {
        if (mutable.value.section == section && mutable.value.screen !is Screen.Detail && mutable.value.screen !is Screen.Reader) return
        cancelTasks()
        retryAction = null
        when (section) {
            MainSection.COMICS -> {
                val saved = comicsCatalog
                if (saved == null || !saved.ready || saved.source != selectedSource) loadCatalog(saved?.recent ?: false)
                else mutable.value = UiState(section, saved.copy(loadingMore = false, moreError = null))
            }
            MainSection.SEARCH -> {
                val saved = searchCatalog
                mutable.value = UiState(section, if (saved?.ready == true && saved.source == selectedSource) saved.copy(loadingMore = false, moreError = null) else Screen.SearchStart)
            }
            else -> mutable.value = UiState(section, Screen.Placeholder(section))
        }
    }

    fun loadCatalog(recent: Boolean) { startCatalog(recent = recent, keyword = null) }

    fun openSource(source: Source) {
        val current = mutable.value.screen as? Screen.Catalog
        if (source == selectedSource && mutable.value.section == MainSection.COMICS && current?.keyword == null) return
        val recent = if (mutable.value.section == MainSection.COMICS) current?.recent ?: false else false
        selectedSource = source
        startCatalog(recent, null)
    }

    fun search(keyword: String) {
        val term = keyword.trim()
        if (term.isNotEmpty()) startCatalog(recent = false, keyword = term)
    }

    private fun startCatalog(recent: Boolean, keyword: String?) {
        cancelTasks()
        val section = if (keyword == null) MainSection.COMICS else MainSection.SEARCH
        val query = Screen.Catalog(
            title = if (keyword != null) "搜索结果" else if (recent && selectedSource == Source.KUAIKAN) "最近上架" else if (recent) "最近更新" else "热门漫画",
            comics = emptyList(), source = selectedSource, recent = recent, keyword = keyword, queryId = ++sequence,
        )
        cursorHistory[query.queryId] = mutableSetOf()
        cursorHistory.keys.retainAll(setOfNotNull(query.queryId, comicsCatalog?.queryId, searchCatalog?.queryId))
        remember(query)
        retryAction = if (keyword == null) ({ loadCatalog(recent) }) else ({ search(keyword) })
        mutable.value = UiState(section, query, loading = true)
        task = viewModelScope.launch {
            try {
                val page = fetchVisiblePage(query, null)
                val comics = withContext(Dispatchers.Default) { page.comics.distinctBy { it.source to it.id } }
                val result = query.copy(comics = comics, next = page.next, ready = true)
                remember(result)
                mutable.value = UiState(section, result)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.value = mutable.value.copy(loading = false, error = e.message ?: "请求失败") }
        }
    }

    fun loadMore(retry: Boolean = false) {
        val current = mutable.value.screen as? Screen.Catalog ?: return
        val cursor = current.next ?: return
        if (!current.ready || current.loadingMore || pageTask?.isActive == true || (current.moreError != null && !retry)) return
        val loading = current.copy(loadingMore = true, moreError = null)
        remember(loading)
        mutable.value = mutable.value.copy(screen = loading)
        pageTask = viewModelScope.launch {
            try {
                val page = fetchVisiblePage(current, cursor)
                val visible = mutable.value.screen as? Screen.Catalog ?: return@launch
                if (visible.queryId != current.queryId || visible.next != cursor) return@launch
                val seen = cursorHistory.getOrPut(current.queryId) { mutableSetOf() }.apply { add(cursor) }.toSet()
                val merged = withContext(Dispatchers.Default) { PaginationPolicy.merge(visible.comics, page.comics, page.next, seen) }
                val latest = mutable.value.screen as? Screen.Catalog ?: return@launch
                if (latest.queryId != current.queryId || latest.next != cursor) return@launch
                val updated = latest.copy(comics = merged.comics, next = merged.next, loadingMore = false,
                    moreError = if (merged.noNewContent) "暂无新内容，可重试" else null)
                remember(updated)
                mutable.value = mutable.value.copy(screen = updated)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val visible = mutable.value.screen as? Screen.Catalog ?: return@launch
                if (visible.queryId != current.queryId) return@launch
                val updated = visible.copy(loadingMore = false, moreError = e.message ?: "加载更多失败")
                remember(updated)
                mutable.value = mutable.value.copy(screen = updated)
            }
        }
    }

    fun open(comic: Comic) {
        if (ContentBlocklist.blocks(comic.title)) return
        (mutable.value.screen as? Screen.Catalog)?.let { returnCatalog = it.copy(loadingMore = false) }
        val pending = Screen.Detail(ComicDetail(comic, emptyList()), ready = false)
        detail = pending
        mutable.value = mutable.value.copy(screen = pending)
        load({ open(comic) }) { Screen.Detail(repository.detail(comic)).also { detail = it } }
    }

    private suspend fun fetchVisiblePage(catalog: Screen.Catalog, initialCursor: String?): ComicPage {
        var cursor = initialCursor
        val visited = mutableSetOf<String?>()
        repeat(5) {
            if (!visited.add(cursor)) return ComicPage(emptyList(), null)
            val page = if (catalog.keyword == null) repository.list(catalog.recent, catalog.source, cursor)
                else repository.search(catalog.keyword, catalog.source, cursor)
            val visible = withContext(Dispatchers.Default) { page.comics.filterNot { ContentBlocklist.blocks(it.title) } }
            val next = page.next?.takeUnless { it in visited }
            if (visible.isNotEmpty() || next == null) return ComicPage(visible, next)
            cursor = next
        }
        return ComicPage(emptyList(), cursor)
    }

    fun read(chapter: Chapter) {
        val current = detail?.detail ?: return
        mutable.value = mutable.value.copy(screen = Screen.Reader(current, chapter, emptyList(), ready = false))
        load({ read(chapter) }) { Screen.Reader(current, chapter, repository.pages(current.comic, chapter)) }
    }

    fun page(delta: Int) {
        val reader = mutable.value.screen as? Screen.Reader ?: return
        val next = reader.index + delta
        if (next in reader.pages.indices) mutable.value = mutable.value.copy(screen = reader.copy(index = next))
    }

    fun retry() { retryAction?.invoke() }

    fun back(): Boolean {
        cancelTasks()
        retryAction = null
        val target = when (val screen = mutable.value.screen) {
            is Screen.Reader -> detail
            is Screen.Detail -> returnCatalog
            is Screen.Catalog -> if (screen.keyword != null) Screen.SearchStart else null
            is Screen.Placeholder, Screen.SearchStart -> comicsCatalog?.takeIf { it.ready }
            null -> null
        } ?: return false
        val section = when (target) {
            is Screen.Catalog -> if (target.keyword == null) MainSection.COMICS else MainSection.SEARCH
            Screen.SearchStart -> MainSection.SEARCH
            else -> mutable.value.section
        }
        mutable.value = UiState(section, target)
        return true
    }

    private fun load(again: () -> Unit, block: suspend () -> Screen) {
        cancelTasks()
        retryAction = again
        mutable.value = mutable.value.copy(loading = true, error = null)
        task = viewModelScope.launch {
            try { mutable.value = mutable.value.copy(screen = block(), loading = false, error = null) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.value = mutable.value.copy(loading = false, error = e.message ?: "请求失败") }
        }
    }

    private fun remember(catalog: Screen.Catalog) {
        if (catalog.keyword == null) comicsCatalog = catalog else searchCatalog = catalog
    }

    private fun cancelTasks() {
        task?.cancel()
        pageTask?.cancel()
        task = null
        pageTask = null
    }
}
